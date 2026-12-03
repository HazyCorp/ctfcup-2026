(ns portal.telemetry.store
  (:require [portal.json :as json]
            [clojure.walk :as walk]
            [portal.workorders.service :as workorders]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.config :as config])
  (:import (java.time Instant Duration)
           (java.time.temporal ChronoUnit)
           (java.sql Timestamp)
           (java.security MessageDigest)
           (java.util UUID)))

(defn datasource
  [cfg]
  (when-not (and (:telemetry-database-url cfg)
                 (:telemetry-database-user cfg)
                 (:telemetry-database-password cfg))
    (throw (ex-info "Telemetry history database configuration is required"
                    {:code :history-config-missing})))
  (db/datasource {:database-url (:telemetry-database-url cfg)
                  :database-user (:telemetry-database-user cfg)
                  :database-password (:telemetry-database-password cfg)
                  :database-pool-size (or (:telemetry-database-pool-size cfg) 4)}))

(defn migrate-history! [history-ds] (db/migrate! history-ds "history-migrations/index.edn"))

(defn- instant
  [value]
  (cond (instance? Instant value) value
        (instance? Timestamp value) (.toInstant ^Timestamp value)
        (string? value) (Instant/parse value)
        :else (throw (ex-info "Invalid event timestamp" {}))))

(def id-fields [:event-id :organization-id :district-id :asset-id])

(def time-fields [:measured-at :received-at])

(defn- wire-event
  [event]
  (-> (reduce #(update %1 %2 str) event id-fields)
      (#(reduce (fn [m key] (update m key (comp str instant))) % time-fields))
      (update :value double)))

(defn- read-event
  [payload]
  (-> (reduce #(update %1 %2 d/uuid) payload id-fields)
      (#(reduce (fn [m key] (update m key (comp Timestamp/from instant))) % time-fields))))

(defn- fingerprint
  [payload legacy?]
  (let [value (cond-> (dissoc payload :received-at :quality :source-quality)
                (not legacy?) (assoc :source-quality
                                     (or (:source-quality payload) (:quality payload))))
        ;; Legacy rows stored the source quality but not the incident envelope, so we
        ;; only compare the fields the old schema actually kept.
        value (if legacy?
                (-> (select-keys value
                                 [:event-id :organization-id :district-id :asset-id :source-id :epoch
                                  :sequence :measured-at :value :unit])
                    (update :value double)
                    ;; PostgreSQL projections round timestamps to microseconds.
                    (update :measured-at #(str (.truncatedTo (.plusNanos (instant %) 500)
                                                             ChronoUnit/MICROS))))
                value)
        canonical (walk/postwalk #(if (map? %) (into (sorted-map) %) %) value)]
    (.formatHex (java.util.HexFormat/of)
                (.digest (MessageDigest/getInstance "SHA-256")
                         (.getBytes (json/generate-string canonical) "UTF-8")))))

(def quality-rank {"good" 0 "uncertain" 1 "bad" 2 "invalid" 3})

(defn- aggregate!
  [tx event]
  (doseq [kind ["minute" "hour"]]
    (let [{:keys [organization-id asset-id source-id measured-at value unit quality]} event]
      (db/execute!
       tx
       ["INSERT INTO telemetry_aggregates(organization_id,asset_id,source_id,interval_kind,bucket,unit,sample_count,sum_value,min_value,max_value,quality_rank)
                       VALUES (?,?,?,?,date_trunc(?,?::timestamptz),?,1,?,?,?,?)
                       ON CONFLICT(asset_id,source_id,interval_kind,bucket,unit) DO UPDATE SET
                       sample_count=telemetry_aggregates.sample_count+1,sum_value=telemetry_aggregates.sum_value+excluded.sum_value,
                       min_value=least(telemetry_aggregates.min_value,excluded.min_value),max_value=greatest(telemetry_aggregates.max_value,excluded.max_value),
                       quality_rank=greatest(telemetry_aggregates.quality_rank,excluded.quality_rank)"
        organization-id asset-id source-id kind kind measured-at unit value value value
        (get quality-rank quality 3)]))))

(defn persist-history-batch!
  "Commit receipts, raw measurements and aggregates in one history transaction.
   Return canonical first-write events; only a new receipt updates aggregates."
  ([history-ds events] (persist-history-batch! history-ds events {}))
  ([history-ds events {:keys [legacy? skip-aggregates?]}]
   (jdbc/with-transaction [tx history-ds]
     (mapv
      (fn [event]
        (let
          [payload (wire-event event)
           hash (fingerprint payload legacy?)
           inserted
           (db/execute-one!
            tx
            ["INSERT INTO telemetry_receipts(event_id,organization_id,received_at,payload,payload_hash,legacy,measured_at) VALUES (?,?,?,?,?,?,?) ON CONFLICT DO NOTHING RETURNING event_id"
             (:event-id event) (:organization-id event)
             (Timestamp/from (instant (:received-at event))) (db/jsonb payload) hash
             (boolean legacy?) (Timestamp/from (instant (:measured-at event)))])]
          (if inserted
            (let [canonical (read-event payload)
                  {:keys [event-id organization-id district-id source-id asset-id epoch sequence
                          measured-at received-at value unit quality]}
                  canonical]
              (db/execute!
               tx
               ["INSERT INTO telemetry_history(event_id,organization_id,district_id,source_id,asset_id,epoch,sequence,measured_at,received_at,value,unit,quality) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)"
                event-id organization-id district-id source-id asset-id epoch sequence measured-at
                received-at value unit quality])
              (when-not skip-aggregates? (aggregate! tx canonical))
              canonical)
            (let [receipt
                  (db/execute-one!
                   tx
                   ["SELECT payload,payload_hash,legacy FROM telemetry_receipts WHERE event_id=?"
                    (:event-id event)])]
              (when-not (if (or legacy? (:legacy receipt))
                          (= (fingerprint (:payload receipt) true) (fingerprint payload true))
                          (= (:payload-hash receipt) hash))
                (throw (ex-info "Event identifier reused with a different payload"
                                {:code :telemetry-event-conflict})))
              (read-event (:payload receipt))))))
      events))))

(defn- copy-legacy-aggregate!
  [history-ds row]
  (jdbc/with-transaction [tx history-ds]
    (let
      [{:keys [organization-id asset-id source-id interval-kind bucket sample-count sum-value
               min-value max-value]}
       row
       old
       (db/execute-one!
        tx
        ["SELECT * FROM legacy_aggregate_receipts WHERE asset_id=? AND source_id=? AND interval_kind=? AND bucket=? FOR UPDATE"
         asset-id source-id interval-kind (Timestamp/from bucket)])
       delta (- sample-count (or (:sample-count old) 0))
       delta-sum (- sum-value (or (:sum-value old) 0.0))
       ;; Keep the original receipt key for idempotent late additions.
       unit (or (:unit old) "")]
      (when (neg? delta)
        (throw (ex-info "Legacy aggregate was reduced during migration"
                        {:code :legacy-history-changed})))
      (when (pos? delta)
        (db/execute!
         tx
         ["INSERT INTO telemetry_aggregates(organization_id,asset_id,source_id,interval_kind,bucket,unit,sample_count,sum_value,min_value,max_value,quality_rank,unit_verified)
                         VALUES (?,?,?,?,?,?,?,?,?,?,1,false) ON CONFLICT(asset_id,source_id,interval_kind,bucket,unit) DO UPDATE SET
                         sample_count=telemetry_aggregates.sample_count+excluded.sample_count,sum_value=telemetry_aggregates.sum_value+excluded.sum_value,
                         min_value=least(telemetry_aggregates.min_value,excluded.min_value),max_value=greatest(telemetry_aggregates.max_value,excluded.max_value),quality_rank=greatest(telemetry_aggregates.quality_rank,1),unit_verified=false"
          organization-id asset-id source-id interval-kind (Timestamp/from bucket) unit delta
          delta-sum min-value max-value])
        (db/execute!
         tx
         ["INSERT INTO legacy_aggregate_receipts(asset_id,source_id,interval_kind,bucket,sample_count,sum_value,unit) VALUES (?,?,?,?,?,?,?)
                         ON CONFLICT(asset_id,source_id,interval_kind,bucket) DO UPDATE SET sample_count=excluded.sample_count,sum_value=excluded.sum_value"
          asset-id source-id interval-kind (Timestamp/from bucket) sample-count sum-value unit])))))

(defn- recover-processing-times! [app history-ds]
  ;; The old application marker contains only an ID and a processing time.
  ;; Only the historian can date events which have since left telemetry_current.
  (loop [cursor nil]
    (let [q "SELECT event_id FROM processed_events WHERE handler='telemetry' AND measured_at IS NULL"
          ids (mapv (comp str :event-id)
                    (db/execute! app (if cursor
                                       [(str q " AND event_id>?::uuid ORDER BY event_id LIMIT 1000") cursor]
                                       [(str q " ORDER BY event_id LIMIT 1000")])))]
      (when (seq ids)
        (let [times (:times (db/execute-one! history-ds
                              ["SELECT jsonb_object_agg(event_id,measured_at) AS times FROM telemetry_receipts
                                WHERE event_id IN (SELECT value::uuid FROM jsonb_array_elements_text(?::jsonb))"
                               (db/jsonb ids)]))]
          (when times
            (db/execute! app
              ["UPDATE processed_events SET measured_at=t.value::timestamptz FROM jsonb_each_text(?::jsonb) t
                WHERE handler='telemetry' AND event_id=t.key::uuid AND measured_at IS NULL"
               (db/jsonb times)])))
        (recur (peek ids))))))

(defn- recover-projection-receipts!
  "Restore missing identities without replaying effects. Raw history from the
   historical application database and its current projection survive upgrades."
  [app history-ds]
  (when-not (db/execute-one! app ["SELECT 1 FROM bootstrap_state WHERE phase='telemetry-receipt-recovery'"])
    (doseq [[table order cursor-of]
            [["telemetry_current" "asset_id,source_id" (juxt :asset-id :source-id)]
             ["telemetry_history" "received_at,event_id" (juxt (comp #(Timestamp/from %) :received-at) :event-id)]]]
      (let [base (str "SELECT * FROM " table)]
        (loop [cursor nil]
          (let [batch (db/execute!
                       app (if cursor
                             (into [(str base " WHERE (" order ")>(?,?) ORDER BY " order " LIMIT 1000")] cursor)
                             [(str base " ORDER BY " order " LIMIT 1000")]))]
            (when (seq batch)
              (db/execute! history-ds
                ["INSERT INTO telemetry_receipts(event_id,organization_id,received_at,measured_at,payload,legacy)
                  SELECT (p->>'event-id')::uuid,(p->>'organization-id')::uuid,(p->>'received-at')::timestamptz,
                         (p->>'measured-at')::timestamptz,p,true
                  FROM jsonb_array_elements(?::jsonb) p ON CONFLICT DO NOTHING"
                 (db/jsonb (mapv wire-event batch))])
              (recur (cursor-of (last batch))))))))
    (recover-processing-times! app history-ds)
    (db/execute! app ["INSERT INTO bootstrap_state(phase) VALUES ('telemetry-receipt-recovery')"])))

(defn migrate-legacy-history!
  "Copy retained legacy history in bounded batches. Rescan on bootstrap to catch late writers."
  ([app-ds history-ds] (migrate-legacy-history! app-ds history-ds {}))
  ([app-ds history-ds cfg]
   (let [{:keys [raw-days minute-days hour-days]} (config/telemetry-retention cfg)]
     (jdbc/with-transaction [app app-ds
                             {:isolation :repeatable-read}]
       (db/execute! app ["SET LOCAL lock_timeout='60s'"])
       (db/execute! app ["SELECT pg_advisory_xact_lock(734967205)"])
       (db/execute! app ["LOCK TABLE telemetry_history,telemetry_aggregates IN SHARE MODE"])
       (let
         [count-copied
          (loop [cursor nil
                 copied 0]
            (let
              [batch
               (db/execute!
                app
                (if cursor
                  ["SELECT * FROM telemetry_history WHERE received_at>=now()-(?::int * interval '1 day') AND (received_at,event_id)>(?,?) ORDER BY received_at,event_id LIMIT 1000"
                   raw-days (Timestamp/from (:received-at cursor)) (:event-id cursor)]
                  ["SELECT * FROM telemetry_history WHERE received_at>=now()-(?::int * interval '1 day') ORDER BY received_at,event_id LIMIT 1000"
                   raw-days]))]
              (if (empty? batch)
                copied
                (do (persist-history-batch! history-ds batch {:legacy? true :skip-aggregates? true})
                    (recur (last batch) (+ copied (count batch)))))))
          aggregate-count
          (loop [cursor nil
                 copied 0]
            (let
              [query
               "SELECT a.* FROM telemetry_aggregates a WHERE ((a.interval_kind='minute' AND a.bucket>=now()-(?::int * interval '1 day')) OR (a.interval_kind='hour' AND a.bucket>=now()-(?::int * interval '1 day')))"
               batch
               (db/execute!
                app
                (if cursor
                  [(str
                    query
                    " AND (a.asset_id,a.source_id,a.interval_kind,a.bucket)>(?,?,?,?) ORDER BY a.asset_id,a.source_id,a.interval_kind,a.bucket LIMIT 1000")
                   minute-days hour-days (:asset-id cursor) (:source-id cursor)
                   (:interval-kind cursor) (Timestamp/from (:bucket cursor))]
                  [(str query
                        " ORDER BY a.asset_id,a.source_id,a.interval_kind,a.bucket LIMIT 1000")
                   minute-days hour-days]))]
              (if (empty? batch)
                copied
                (do (doseq [row batch] (copy-legacy-aggregate! history-ds row))
                    (recur (last batch) (+ copied (count batch)))))))]
         (recover-projection-receipts! app history-ds)
         (db/execute!
          app
          ["INSERT INTO bootstrap_state(phase,details) VALUES ('telemetry-history-copy',?) ON CONFLICT(phase) DO UPDATE SET completed_at=now(),details=excluded.details"
           (db/jsonb {:raw_records count-copied
                      :aggregate_records aggregate-count
                      :source_tables_preserved true})])
         {:raw-records count-copied
          :aggregate-records aggregate-count
          :source-tables-preserved true})))))

(defn- overview [tx member]
  (let [[scope & districts] (org/district-scope member "district_id")
        where (str " WHERE organization_id=? AND " scope)
        params (cons (:organization-id member) districts)
        crew? (workorders/crew-only? member)
        counts (db/execute-one! tx
                 (into [(str "SELECT (SELECT count(*) FROM assets" where ") AS assets,"
                             "(SELECT count(*) FROM incidents" where " AND status<>'resolved') AS incidents,"
                             "(SELECT count(*) FROM workorders" where " AND status NOT IN ('closed','cancelled')"
                             (when crew? " AND assignee_id=?") ") AS workorders,"
                             "count(*) FILTER (WHERE least(received_at,measured_at)+interval '30 seconds'<now()) AS stale,"
                             "min(least(received_at,measured_at)+interval '30 seconds') FILTER "
                             "(WHERE least(received_at,measured_at)+interval '30 seconds'>=now()) AS next_stale_at "
                             "FROM telemetry_current" where
                             " AND EXISTS (SELECT 1 FROM assets a WHERE a.id=telemetry_current.asset_id"
                             " AND a.organization_id=telemetry_current.organization_id AND a.district_id=telemetry_current.district_id)")]
                       (concat params params params (when crew? [(:user-id member)]) params)))]
    {:counts counts
     :attention (db/execute! tx
                  (into [(str "SELECT id,title,priority,status,created_at FROM incidents" where
                              " AND status<>'resolved' ORDER BY created_at DESC,id LIMIT 50")] params))}))

(defn latest [ds member query]
  (let [[scope & districts] (org/district-scope member "t.district_id")
        limit (d/page-size query 1000 1000)
        cursor (get query "cursor")
        [_ asset source] (when (string? cursor)
                           (re-matches #"([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})\|([A-Za-z0-9_-]{1,64})" cursor))]
    (when (and cursor (nil? source)) (d/fail! 400 :invalid-cursor "Некорректный курсор измерений"))
    (jdbc/with-transaction [tx ds {:read-only true :isolation :repeatable-read}]
      (let [rows (db/execute! tx
                   (into [(str "SELECT t.*,least(t.received_at,t.measured_at)<now()-interval '30 seconds' AS stale,"
                               "left(a.designation,120) AS designation FROM telemetry_current t JOIN assets a "
                               "ON a.id=t.asset_id AND a.organization_id=t.organization_id AND a.district_id=t.district_id "
                               "WHERE t.organization_id=? AND " scope
                               (when source " AND (t.asset_id,t.source_id)>(?,?)")
                               " ORDER BY t.asset_id,t.source_id LIMIT ?")]
                         (concat [(:organization-id member)] districts (when source [(d/uuid asset) source]) [(inc limit)])))
            items (vec (take limit rows))
            more? (> (count rows) limit)
            last-row (peek items)
            at (:at (db/execute-one! tx ["SELECT now() AS at"]))]
        (cond-> {:items items :truncated more? :as-of at}
          more? (assoc :next-cursor (str (:asset-id last-row) "|" (:source-id last-row)))
          (= "overview" (get query "view")) (merge (overview tx member)))))))

(defn purge-history-receipts!
  ([history-ds] (purge-history-receipts! history-ds {}))
  ([history-ds cfg]
   (let [{:keys [dedup-days hour-days]} (config/telemetry-retention cfg)]
     (db/execute! history-ds
       ["DELETE FROM telemetry_receipts WHERE received_at<now()-(?::int * interval '1 day')
         AND measured_at<now()-(?::int * interval '1 day')"
        dedup-days hour-days]))))

(defn- interval!
  [query cfg]
  (let [{:keys [raw-days minute-days hour-days]} (config/telemetry-retention cfg)
        horizons
        {"raw" (* raw-days 86400) "minute" (* minute-days 86400) "hour" (* hour-days 86400)}
        now (Instant/now)
        to (if-let [value (get query "to")]
             (d/instant! value)
             now)
        from (if-let [value (get query "from")]
               (d/instant! value)
               (.minusSeconds to 900))
        duration (Duration/between from to)
        requested (get query "resolution" "auto")
        resolution (if (= requested "auto")
                     (cond (and (not (pos? (.compareTo duration (Duration/ofMinutes 15))))
                                (not (.isBefore from (.minusSeconds now (get horizons "raw")))))
                           "raw"
                           (and (not (pos? (.compareTo duration (Duration/ofDays 7))))
                                (not (.isBefore from (.minusSeconds now (get horizons "minute")))))
                           "minute"
                           :else "hour")
                     requested)
        max-seconds (get horizons resolution)]
    (when-not (and max-seconds
                   (.isAfter to from)
                   (not (.isAfter to (.plusSeconds from max-seconds)))
                   (not (.isAfter to (.plusSeconds now 300)))
                   (not (.isBefore from (.minusSeconds now (+ max-seconds 60)))))
      (d/fail! 400 :invalid-interval "Некорректный интервал или разрешение графика"))
    {:from from :to to :resolution resolution}))

(defn history
  ([app-ds history-ds member asset-id query] (history app-ds history-ds member asset-id query {}))
  ([app-ds history-ds member asset-id query cfg]
   (let
     [asset (d/entity! app-ds member "assets" asset-id)
      {:keys [from to resolution] :as interval} (interval! query cfg)
      raw? (= resolution "raw")
      limit (if raw? 1000 10000)
      bounds (when-not raw?
               ;; All historian connections use UTC for date_trunc when persisting buckets.
               (let [step (if (= resolution "minute") ChronoUnit/MINUTES ChronoUnit/HOURS)
                     end (.truncatedTo to step)]
                 {:bucket-from (.truncatedTo from step)
                  :bucket-to (if (= end to) end (.plus end 1 step))}))
      rows
      (if raw?
        (db/execute!
         history-ds
         ["SELECT value,unit,quality,measured_at,received_at,source_id,epoch,sequence,event_id FROM telemetry_history
                                        WHERE organization_id=? AND asset_id=? AND received_at>now()-(?::int * interval '1 day') AND measured_at>=? AND measured_at<?
                                        ORDER BY measured_at DESC,received_at DESC,event_id LIMIT 1001"
          (:organization-id member) (:id asset) (:raw-days (config/telemetry-retention cfg))
          (Timestamp/from from) (Timestamp/from to)])
        (db/execute!
         history-ds
         ["SELECT sum_value/sample_count AS value,min_value,max_value,'sample_mean' AS aggregation,
                                        CASE WHEN unit_verified THEN unit ELSE '' END AS unit,unit_verified,
                                        CASE quality_rank WHEN 0 THEN 'good' WHEN 1 THEN 'uncertain' WHEN 2 THEN 'bad' ELSE 'invalid' END AS quality,
                                        bucket AS measured_at,source_id,sample_count FROM telemetry_aggregates
                                        WHERE organization_id=? AND asset_id=? AND interval_kind=? AND bucket>=? AND bucket<?
                                        ORDER BY bucket DESC,source_id,telemetry_aggregates.unit LIMIT 10001"
          (:organization-id member) (:id asset) resolution (Timestamp/from (:bucket-from bounds))
          (Timestamp/from (:bucket-to bounds))]))]
     (assoc (merge interval bounds) :items (vec (take limit rows)) :truncated (> (count rows) limit)))))
