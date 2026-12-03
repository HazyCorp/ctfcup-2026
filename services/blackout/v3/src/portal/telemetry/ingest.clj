(ns portal.telemetry.ingest
  (:refer-clojure :exclude [run!])
  (:require [portal.json :as json]
            [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.config :as config]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.domain-support :as domain]
            [portal.files.service :as files]
            [portal.messaging.nats :as nats]
            [portal.telemetry.store :as store]
            [portal.telemetry.packet :as packet])
  (:import (java.util UUID Base64)
           (java.time Instant Duration)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.sql Connection Timestamp)))

(defn- parse-event
  [ds subject event]
  (let [{:keys [event_id organization_id district_id source_id asset_id epoch sequence measured_at
                value unit quality]}
        event]
    (when-not (and (= subject (str "telemetry." organization_id "." district_id "." source_id))
                   (string? source_id)
                   (re-matches #"[A-Za-z0-9_-]{1,64}" source_id)
                   (integer? epoch)
                   (not (neg? epoch))
                   (integer? sequence)
                   (not (neg? sequence))
                   (number? value)
                   (Double/isFinite (double value))
                   (string? unit)
                   (<= (count unit) 32)
                   (contains? #{"good" "uncertain" "bad" "invalid"} quality))
      (throw (ex-info "Invalid telemetry envelope" {:code :invalid-telemetry})))
    (when-let [incident (:incident event)]
      (when-not (and (= source_id "simulator")
                     (map? incident)
                     (string? (:title incident))
                     (<= 1 (count (:title incident)) 200)
                     (string? (:description incident))
                     (<= (count (:description incident)) 2000)
                     (contains? #{"normal" "high" "critical"} (:priority incident)))
        (throw (ex-info "Invalid simulator incident" {:code :invalid-simulator-incident}))))
    (let [measured (Instant/parse measured_at)
          now (Instant/now)]
      (with-meta
       {:event-id (UUID/fromString event_id)
        :organization-id (UUID/fromString organization_id)
        :district-id (UUID/fromString district_id)
        :source-id source_id
        :asset-id (UUID/fromString asset_id)
        :epoch epoch
        :sequence sequence
        :measured-at (Timestamp/from measured)
        :received-at (Timestamp/from now)
        :value (double value)
        :unit unit
        :source-quality quality
        :quality (if (.isAfter measured (.plusSeconds now 300)) "invalid" quality)
        :incident (:incident event)}
       ;; The history fingerprint keeps its original format across upgrades. Only
       ;; the current delivery's provenance can authorize creating a system incident.
       {:simulator-incident? (boolean (packet/simulator-incident? ds event))}))))

(defn- incident!
  [tx event]
  (when-let [{:keys [title description priority]} (:incident event)]
    (let
      [id (UUID/nameUUIDFromBytes (.getBytes (str "simulator-incident:" (:event-id event)) "UTF-8"))
       actor (UUID/fromString "00000000-0000-4000-8000-000000000900")
       row
       (db/execute-one!
        tx
        ["INSERT INTO incidents(id,organization_id,district_id,asset_id,title,description,priority,author_id,source_event_id)
                                   VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(source_event_id) DO NOTHING RETURNING id"
         id (:organization-id event) (:district-id event) (:asset-id event) title description
         priority actor (:event-id event)])]
      (when row
        (domain/audit-event! tx
                             {:organization-id (:organization-id event) :user-id actor}
                             (:district-id event)
                             "incident" id
                             "detected" {:origin "simulator"
                                         :source_event_id (str (:event-id event))
                                         :asset_id (str (:asset-id event))})))))

(defn validate-source!
  [ds event]
  (let [{:keys [asset-id organization-id district-id source-id]} event]
    (when-not
      (db/execute-one!
       ds
       ["SELECT a.id FROM assets a JOIN telemetry_sources s ON s.organization_id=a.organization_id AND s.district_id=a.district_id
                                  WHERE a.id=? AND a.organization_id=? AND a.district_id=? AND s.source_id=? AND s.enabled"
        asset-id organization-id district-id source-id])
      (throw (ex-info "Unknown telemetry source or asset" {:code :invalid-telemetry-source}))))
  event)

(defn save-event!
  [tx event simulator-incident?]
  (validate-source! tx event)
  (let [{:keys [event-id organization-id district-id source-id asset-id epoch sequence measured-at
                received-at value unit quality]}
        event]
    (when
      (db/execute-one!
       tx
       ["INSERT INTO processed_events(handler,event_id,measured_at) VALUES ('telemetry',?,?)
         ON CONFLICT DO NOTHING RETURNING event_id"
        event-id measured-at])
      (db/execute!
       tx
       ["INSERT INTO telemetry_current(event_id,organization_id,district_id,source_id,asset_id,epoch,sequence,measured_at,received_at,value,unit,quality)
                       VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(asset_id,source_id) DO UPDATE SET
                       event_id=excluded.event_id,epoch=excluded.epoch,sequence=excluded.sequence,measured_at=excluded.measured_at,
                       received_at=excluded.received_at,value=excluded.value,unit=excluded.unit,quality=excluded.quality
                       WHERE (excluded.epoch,excluded.sequence)>(telemetry_current.epoch,telemetry_current.sequence)"
        event-id organization-id district-id source-id asset-id epoch sequence measured-at
        received-at value unit quality])
      (when (and simulator-incident? (= "good" quality)) (incident! tx event))
      true)))

(defn- transient-failure?
  [error]
  (some (fn [cause]
          (and (instance? java.sql.SQLException cause)
               (not (contains? #{"22" "23"}
                               (some-> (.getSQLState ^java.sql.SQLException cause)
                                       (subs 0 2))))))
        (take-while some? (iterate #(.getCause ^Throwable %) error))))

(defn- prepare-event [ds subject payload]
  (validate-source! ds (parse-event ds subject payload)))

(defn- persist-events! [ds history-ds messages]
  (let [inputs (mapv #(prepare-event ds (.getSubject %)
                                     (json/parse-string (String. ^bytes (.getData %) "UTF-8") true))
                     messages)
        events (store/persist-history-batch! history-ds inputs)]
    (jdbc/with-transaction [tx ds]
      (doseq [[event input] (map vector events inputs)]
        (save-event! tx event (:simulator-incident? (meta input)))))))

(defn- subject-scope [ds subject]
  (when-let [[_ org district] (re-matches #"telemetry\.([^.]+)\.([^.]+)\.[A-Za-z0-9_-]{1,64}" subject)]
    ;; Invalid identifiers have no organization scope. A failed database read
    ;; must reach the caller so JetStream retries the diagnostic write.
    (when-let [ids (try (mapv #(UUID/fromString %) [org district])
                        (catch IllegalArgumentException _ nil))]
      (when (every? true? (map #(.equalsIgnoreCase ^String %1 (str %2)) [org district] ids))
        (db/execute-one! ds
          (into ["SELECT organization_id,id AS district_id FROM districts WHERE organization_id=? AND id=?"] ids))))))

(defn- record-failure! [ds connection message]
  (let [subject (.getSubject message)
        data (.getData message)
        meta (.metaData message)
        sequence (.streamSequence meta)
        published (.toInstant (.timestamp meta))
        legacy-publication (str "telemetry-failed-" sequence)
        legacy-id (UUID/nameUUIDFromBytes (.getBytes legacy-publication StandardCharsets/UTF_8))
        digest (MessageDigest/getInstance "SHA-256")
        ;; JSON length/escaping unambiguously separates the fixed metadata from the raw bytes.
        _ (.update digest (.getBytes (json/generate-string [(.getDomain meta) (.getStream meta)
                                                            sequence (str published) subject]) StandardCharsets/UTF_8))
        hash (.digest digest ^bytes data)
        payload (.encodeToString (Base64/getEncoder) data)
        scope (subject-scope ds subject)
        saved (:id (db/execute-one! ds
                     ["SELECT portal_record_ingest_failure(?,?,?,?,?,?,?,?,?) AS id"
                      (ids/uuid7) legacy-id hash (Timestamp/from published) (:organization-id scope)
                      (:district-id scope) subject payload (Math/toIntExact (.deliveredCount meta))]))
        publication (if (= saved legacy-id) legacy-publication (str "telemetry-failed-" saved))]
    ;; The database owns the complete payload. A base64 notification about a large
    ;; packet must still fit the stream's 1 MiB per-message limit.
    (nats/publish! connection "failed.ingest" publication
      (cond-> {:id (str saved) :subject subject :stream_sequence sequence
               :error_code "telemetry_processing_failed" :payload_bytes (alength ^bytes data)}
        (<= (count payload) (* 900 1024)) (assoc :payload_base64 payload)))))

(defn ingest-message!
  [ds history-ds connection message]
  (try
    (persist-events! ds history-ds [message])
    (.ack message)
    (catch Exception error
      (if (and (not (transient-failure? error)) (>= (.deliveredCount (.metaData message)) 5))
        (try
          (record-failure! ds connection message)
          (.term message)
          (catch Exception _ (.nakWithDelay message (Duration/ofSeconds 5))))
        (.nakWithDelay message (Duration/ofSeconds 1))))))

(defn ingest-batch!
  [ds history-ds connection messages]
  (when (seq messages)
    (try (persist-events! ds history-ds messages)
         (doseq [message messages] (.ack message))
         (catch Exception _
           (doseq [message messages] (ingest-message! ds history-ds connection message))))))

(defn process-replay! [ds history-ds]
  ;; Keep the row locked through the history write and application commit. A
  ;; lost application transaction can safely retry the canonical history receipt.
  (jdbc/with-transaction [tx ds]
    (when-let [row (db/execute-one! tx
                     ["SELECT id,subject,replay_payload FROM failed_messages
                       WHERE replay_available_at<=now() ORDER BY replay_available_at,id LIMIT 1 FOR UPDATE SKIP LOCKED"])]
      (let [before (.setSavepoint ^Connection tx)
            outcome (try
                      (let [input (prepare-event tx (:subject row) (:replay-payload row))
                            event (first (store/persist-history-batch! history-ds [input]))]
                        (save-event! tx event (:simulator-incident? (meta input)))
                        :delivered)
                      (catch Exception error
                        (.rollback ^Connection tx before)
                        (if (transient-failure? error) :retry :failed)))]
        (db/execute! tx
          [(case outcome
             :delivered "UPDATE failed_messages SET replayed_at=now(),replay_available_at=NULL,deliveries=deliveries+1 WHERE id=?"
             :failed "UPDATE failed_messages SET replay_available_at=NULL,last_failed_at=now(),error_code='telemetry_processing_failed',deliveries=deliveries+1 WHERE id=?"
             :retry "UPDATE failed_messages SET replay_available_at=now()+interval '5 seconds',deliveries=deliveries+1 WHERE id=?")
           (:id row)])
        outcome))))

(defn retention!
  [ds history-ds cfg]
  (let [{:keys [raw-days minute-days hour-days dedup-days]} (config/telemetry-retention cfg)]
    (db/execute! history-ds ["SELECT portal_maintain_history_partitions(?::integer)" raw-days])
    (db/execute!
     history-ds
     ["DELETE FROM telemetry_history_default WHERE received_at<now()-(?::int * interval '1 day')"
      raw-days])
    (jdbc/with-transaction [tx history-ds]
      (db/execute! tx
       ["DELETE FROM telemetry_aggregates WHERE (interval_kind='minute' AND bucket<now()-(?::int * interval '1 day')) OR (interval_kind='hour' AND bucket<now()-(?::int * interval '1 day'))"
        minute-days hour-days])
      (store/purge-history-receipts! tx cfg))
    ;; Retain old, unresolvable markers: their measurement time is unknown.
    (db/execute! ds
     ["DELETE FROM processed_events WHERE handler='telemetry' AND processed_at<now()-(?::int * interval '1 day')
       AND measured_at<now()-(?::int * interval '1 day')"
      dedup-days hour-days])))

(defn maintenance!
  [ds history-ds cfg]
  (retention! ds history-ds cfg)
  (db/execute! ds ["SELECT portal_prune_expired_state()"])
  (try (files/cleanup! ds cfg)
       (catch Exception _
         (log/log!
          {:service "ingest" :event "file_cleanup_deferred" :error_code "storage_unavailable"}))))

(defn run!
  [cfg _]
  (with-open [ds (db/datasource cfg)
              history-ds (store/datasource cfg)]
    (loop []
      (try (with-open [connection (nats/connect cfg "ingest")]
             (let [subscription (nats/telemetry-subscription connection)]
               (loop [last-maintenance 0 next-replay 0]
                 (let [now (System/currentTimeMillis)
                       maintain? (> (- now last-maintenance) 60000)]
                   (when maintain? (maintenance! ds history-ds cfg))
                   (ingest-batch! ds
                                  history-ds
                                  connection
                                  (.fetch subscription 100 (Duration/ofMillis 50)))
                   (recur (if maintain? now last-maintenance)
                          (if (< now next-replay) next-replay
                              (if (process-replay! ds history-ds) now (+ now 1000))))))))
           (catch InterruptedException e (throw e))
           (catch Exception _
             (binding [*out* *err*]
               (log/log!
                {:service "ingest" :event "reconnect" :error_code "dependency_unavailable"}))
             (Thread/sleep 1000)))
      (recur))))
