(ns portal.domain-support
  (:require [portal.ids :as ids]
            [portal.json :as json]
            [next.jdbc :as jdbc]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [malli.core :as m]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.organizations.service :as org])
  (:import (java.util UUID)
           (java.time Instant)
           (java.sql Timestamp)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

(def uuid org/uuid)

(def fail! org/fail!)

(def operations #{"dispatcher" "senior_dispatcher"})

(def engineering #{"engineer"})

(def ^:private validator (memoize m/validator))

(defn validate!
  [schema data]
  (when-not ((validator schema) data)
    (fail! 400 :invalid-input "Проверьте обязательные поля и их формат"))
  data)

(defn body
  [request]
  (walk/postwalk
   (fn [v]
     (if (map? v)
       (into {}
             (map (fn [[k x]] [(if (keyword? k) (keyword (str/replace (name k) "_" "-")) k) x]))
             v)
       v))
   (:body-params request)))

(defn context!
  [ds request]
  (when-not (get-in request [:identity :id]) (fail! 401 :unauthorized "Войдите в систему"))
  (or (when (identical? ds (:request-datasource request))
        (:request-membership request))
      (org/require-membership! ds
                              (get-in request [:identity :id])
                              (get-in request [:headers "x-organization-id"]))))

(defn text!
  [v field max-length]
  (when-not (and (string? v) (<= 1 (count (str/trim v)) max-length))
    (fail! 400 :invalid-input (str "Некорректное поле: " field)))
  (str/trim v))

(defn optional-text
  [v max-length]
  (if (nil? v)
    ""
    (if (and (string? v) (<= (count v) max-length))
      v
      (fail! 400 :invalid-input "Текст превышает допустимую длину"))))

(defn instant!
  [value]
  (if (instance? Instant value)
    value
    (try (Instant/parse value)
         (catch Exception _ (fail! 400 :invalid-date "Укажите дату в формате ISO 8601")))))

(defn timestamp [v] (when v (Timestamp/from (instant! v))))

(defn schedule!
  [{:keys [scheduled-start scheduled-end]}]
  (let [start (if scheduled-start (instant! scheduled-start) (Instant/now))
        end (if scheduled-end (instant! scheduled-end) (.plusSeconds start 86400))]
    (when-not (.isAfter end start)
      (fail! 400 :invalid-schedule "Окончание должно быть позже начала"))
    [(Timestamp/from start) (Timestamp/from end)]))

(defn require-version!
  [row version]
  (when-not (and (integer? version) (= (:version row) version))
    (fail! 409 :version-conflict "Документ изменился. Обновите страницу и повторите действие")))

(defn checked-entity!
  "Authorize a persisted row already selected by organization and id."
  [member row]
    (when-not row (fail! 404 :not-found "Объект не найден"))
    ;; Persisted entities have an immediate composite FK (organization_id,
    ;; district_id) to districts. The row lookup already fixed the organization;
    ;; checking the live membership scope needs no second database roundtrip.
    (when-let [district-id (:district-id row)]
      (when-not (or (:all-districts member) (contains? (:district-ids member) district-id))
        (fail! 404 :not-found "Район не найден")))
    row)

(defn entity!
  [ds member table id & [lock?]]
  ;; Identifiers are application constants, never request data.
  (checked-entity! member
    (db/execute-one! ds
      [(str "SELECT * FROM " table " WHERE organization_id=? AND id=?"
            (when lock? " FOR UPDATE"))
       (:organization-id member) (uuid id)])))

(defn entities!
  "Read and authorize a collection in one exchange. Lock in database UUID order
   so overlapping reservations acquire their asset locks consistently."
  [ds member table ids & [lock?]]
  (let [ids (into [] (comp (map uuid) (distinct)) ids)]
    (if (empty? ids)
      []
      (let [rows (db/execute! ds
                   (into [(str "SELECT * FROM " table " WHERE organization_id=? AND id IN ("
                               (str/join "," (repeat (count ids) "?")) ") ORDER BY id"
                               (when lock? " FOR UPDATE"))
                          (:organization-id member)] ids))
            by-id (into {} (map (juxt :id identity)) rows)]
        (mapv #(checked-entity! member (get by-id %)) ids)))))

(defn list-entities
  [ds member table & [extra-sql extra-params columns limit]]
  (let [[scope & params] (org/district-scope member "district_id")]
    (db/execute! ds
                 (into [(str "SELECT " (or columns "*") " FROM "
                             table
                             " WHERE organization_id=? AND "
                             scope
                             (or extra-sql "")
                             " ORDER BY created_at DESC,id LIMIT ?") (:organization-id member)]
                       (concat params extra-params [(or limit 500)])))))

(defn page-size [query default-size max-size]
  (let [size (if-let [n (get query "limit")] (when (string? n) (parse-long n)) default-size)]
    (when-not (and size (<= 1 size max-size))
      (fail! 400 :invalid-limit (str "Размер страницы должен быть от 1 до " max-size)))
    size))

(defn- page-position [query]
  (when-let [cursor (get query "cursor")]
    (let [[at id] (when (string? cursor) (str/split cursor #"\|" 2))]
      (when-not id (fail! 400 :invalid-cursor "Некорректный курсор страницы"))
      [(timestamp at) (uuid id)])))

(defn entity-page
  [ds member table query & [filter-sql {:keys [columns filter-params max-size] :or {max-size 500}}]]
  (let [size (page-size query max-size max-size)
        [stamp id] (page-position query)
        rows (list-entities ds member table
               (str filter-sql (when stamp " AND (created_at<? OR (created_at=? AND id>?))"))
               (concat filter-params (when stamp [stamp stamp id])) columns (inc size))
        items (vec (take size rows))
        last-row (peek items)]
    (cond-> {:items items}
      (> (count rows) size)
      (assoc :next-cursor (str (:created-at last-row) "|" (:id last-row))))))

(defn archive-page
  "Read a scoped, fixed projection in creation order. A JDBC cursor stops as soon
   as the next row would exceed the page budget; one large legacy row travels alone."
  [ds query max-size scoped-sql params & [descending-id?]]
  (let [size (page-size query max-size max-size)
        [stamp id] (page-position query)
        sql (str "SELECT row_to_json(r)::text AS entry FROM (" scoped-sql ") r"
                 (when stamp (if descending-id?
                               " WHERE (created_at,id)<(?,?)"
                               " WHERE (created_at<? OR (created_at=? AND id>?))"))
                 " ORDER BY created_at DESC,id " (if descending-id? "DESC" "ASC") " LIMIT ?")
        statement (into [sql] (concat params (when stamp (if descending-id? [stamp id] [stamp stamp id])) [(inc size)]))]
    (jdbc/with-transaction [tx ds {:read-only true}]
      (dissoc
       (reduce (fn [{:keys [items bytes] :as page} row]
                 (let [^String serialized (:entry row)
                       used (+ bytes (alength (.getBytes serialized StandardCharsets/UTF_8)) 1)]
                   (if (and (seq items) (or (= size (count items)) (> used 1048576)))
                     (let [last-row (peek items)]
                       (reduced (assoc page :next-cursor (str (:created_at last-row) "|" (:id last-row)))))
                     (let [row (json/parse-string-strict serialized true)
                           ;; Keep the same Instant representation as other JDBC metadata readers.
                           item (reduce (fn [r field]
                                          (if (get r field) (update r field instant!) r))
                                        row [:created_at :updated_at :expected_restoration_at
                                             :approved_at :scheduled_start :scheduled_end])]
                       {:items (conj items item) :bytes used}))))
               {:items [] :bytes 0}
               (jdbc/plan tx statement {:fetch-size 4}))
       :bytes))))

(defn document-archive-page
  [ds member query table & [columns predicate params]]
  (let [[scope & districts] (org/district-scope member "t.district_id")]
    (archive-page ds query 500
      (str "SELECT " (or columns "t.*") " FROM " table " t WHERE t.organization_id=? AND " scope predicate)
      (concat [(:organization-id member)] districts params))))

(defn audit-event!
  [tx member district-id entity-type entity-id action details]
  (let [event-id (ids/uuid7)
        oid (:organization-id member)]
    (db/write! tx
      ["WITH event AS (
          INSERT INTO audit(id,organization_id,district_id,actor_id,entity_type,entity_id,action,details)
          VALUES (?,?,?,?,?,?,?,?) RETURNING id)
        INSERT INTO audit_deliveries(id,traceparent) SELECT id,? FROM event"
       event-id oid district-id (:user-id member) entity-type entity-id action
       (db/jsonb details) (log/traceparent)])
    event-id))

(defn stream-workflows? [] (= "true" (System/getenv "PORTAL_STREAM_WORKFLOWS")))

(defn workflow-id [kind member id]
  (str (when (stream-workflows?) "stream/v1/")
       kind "/" (:organization-id member) "/" id))

(defn temporal!
  [tx member district-id subject payload]
  (let [event-id (ids/uuid7)
        stream? (str/starts-with? (:workflow_id payload) "stream/v1/")
        payload (assoc payload :traceparent (log/traceparent))]
    (when (and stream? (= subject "workflow.start"))
      (db/write! tx
        ["INSERT INTO workflow_stream_entities(workflow_id,organization_id,district_id,payload)
          VALUES (?,?,?,?) ON CONFLICT(workflow_id) DO NOTHING"
         (:workflow_id payload) (:organization-id member) district-id (db/jsonb payload)]))
    (db/write!
     tx
     ["INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload) VALUES (?,?,?,?,?,?)"
      event-id (:organization-id member) district-id (if stream? "stream" "temporal") subject
      (db/jsonb payload)])
    event-id))

(defn require-person!
  [tx member district-id user-id role]
  (let [person (org/require-membership! tx user-id (:organization-id member))]
    (when role (org/require-role! person #{role}))
    (org/require-district! tx person district-id)
    (:user-id person)))

(defn reserve-assets!
  "Serialize reservations on asset rows in UUID order, then reject overlaps.
   Callers may skip this when they already hold the asset lock."
  [tx member district-id asset-ids entity-type entity-id starts-at ends-at]
  (let [ids (sort (set (map uuid asset-ids)))]
    (when (empty? ids) (fail! 400 :assets-required "Выберите оборудование"))
    (doseq [asset (entities! tx member "assets" ids true)]
      (when-not (= district-id (:district-id asset))
        (fail! 400 :district-mismatch "Оборудование относится к другому району")))
    (when (db/execute-one! tx
            (into [(str "SELECT id FROM asset_reservations WHERE organization_id=? AND active "
                        "AND starts_at<? AND (ends_at>? OR ends_at<now()) "
                        "AND NOT(entity_type=? AND entity_id=?) AND asset_id IN ("
                        (str/join "," (repeat (count ids) "?")) ") LIMIT 1")
                   (:organization-id member) ends-at starts-at entity-type entity-id] ids))
      (fail! 409 :equipment-conflict "Оборудование уже занято другой работой или переключением"))
    (db/write! tx
      (into [(str "INSERT INTO asset_reservations(id,organization_id,asset_id,entity_type,entity_id,starts_at,ends_at) VALUES "
                  (str/join "," (repeat (count ids) "(?,?,?,?,?,?,?)")))]
            (mapcat (fn [id] [(ids/uuid7) (:organization-id member) id entity-type entity-id starts-at ends-at]) ids)))
    (vec ids)))

(defn execution-conflict
  [tx row entity-type action]
  (:reason (db/execute-one! tx
             ["SELECT portal_equipment_execution_conflict(?,?,?,?,false) AS reason"
              (:organization-id row) entity-type (:id row) action])))

(defn release-assets!
  [tx entity-type entity-id]
  (db/write! tx
               ["UPDATE asset_reservations SET active=false WHERE entity_type=? AND entity_id=?"
                entity-type entity-id]))

(defn request-hash
  [body]
  (.formatHex (java.util.HexFormat/of)
              (.digest (MessageDigest/getInstance "SHA-256")
                       (.getBytes (pr-str (into (sorted-map) body)) "UTF-8"))))

(defn scoped-command
  [tx member request-id]
  (let [org (:organization-id member)
        user (:user-id member)]
    ;; Serialize retries even when two documents receive the same client key.
    (db/execute-one! tx ["SELECT pg_advisory_xact_lock(hashtextextended(?,811))"
                         (str org "/" user "/" request-id)])
    (db/execute-one! tx
      ["SELECT id,entity_type,entity_id,request_hash FROM workflow_commands
        WHERE organization_id=? AND actor_id=? AND coalesce(request_id,id)=?"
       org user request-id])))

(defn existing-command!
  [tx member entity-type entity-id request-id request-hash]
  (when-let [row (scoped-command tx member request-id)]
    (when-not (and (= entity-type (:entity-type row))
                   (= entity-id (:entity-id row))
                   (= request-hash (:request-hash row)))
      (fail! 409 :command-conflict "Идентификатор команды уже использован"))
    row))
