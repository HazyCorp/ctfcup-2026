(ns portal.auth.integrations
  (:require [next.jdbc :as jdbc]
            [malli.core :as m]
            [portal.db :as db]
            [portal.auth :as auth]
            [portal.auth.management :as management]
            [portal.domain-support :as domain]
            [portal.organizations.service :as org])
  (:import [java.util UUID]
           [java.time Instant]))

(def schema
  [:map [:event_id :string] [:district_id :string] [:source_id [:string {:min 1 :max 64}]]
   [:asset_id :string] [:epoch [:int {:min 0}]] [:sequence [:int {:min 0}]] [:measured_at :string]
   [:value :double] [:unit [:string {:max 32}]]
   [:quality [:enum "good" "uncertain" "bad" "invalid"]]])

(def ^:private valid-packet? (m/validator schema))

(defn sources
  [ds request]
  (let [member (management/admin! ds request)]
    {:items
     (db/execute!
      ds
      ["SELECT * FROM telemetry_sources WHERE organization_id=? ORDER BY district_id,source_id"
       (:organization-id member)])}))

(defn create-source!
  [ds request]
  (let [member (management/admin! ds request)
        {:keys [district_id source_id]} (:body-params request)]
    (when-not (and (string? source_id) (re-matches #"[A-Za-z0-9_-]{1,64}" source_id))
      (auth/failure 400
                    :invalid_source
                    "Идентификатор источника: 1–64 латинские буквы, цифры, '_' или '-'."))
    (db/with-transaction [tx ds]
      (let
        [district (org/require-district! tx member district_id)
         row
         (db/execute-one!
          tx
          ["INSERT INTO telemetry_sources(organization_id,district_id,source_id) VALUES (?,?,?) RETURNING *"
           (:organization-id member) district source_id])]
        (domain/audit-event! tx
                             member
                             district
                             "telemetry_source"
                             (UUID/nameUUIDFromBytes
                              (.getBytes (str (:organization-id member) "/" district "/" source_id)
                                         "UTF-8"))
                             "created" {:source_id source_id})
        row))))

(defn submit!
  [ds decoder request]
  (let [machine (management/machine! ds decoder request "telemetry:write")
        input (:body-params request)
        input (if (number? (:value input)) (update input :value double) input)
        oid (:organization-id machine)]
    (when-not (and (valid-packet? input)
                   (re-matches #"[A-Za-z0-9_-]{1,64}" (:source_id input))
                   (Double/isFinite (double (:value input))))
      (auth/failure 400 :invalid_telemetry "Некорректный пакет телеметрии."))
    (when (and (:organization_id input) (not= (str oid) (:organization_id input)))
      (auth/failure 403 :forbidden "Источник не имеет доступа к организации."))
    (let [event-id (org/uuid (:event_id input))
          district-id (org/uuid (:district_id input))
          asset-id (org/uuid (:asset_id input))
          _ (try (Instant/parse (:measured_at input))
                 (catch Exception _
                   (auth/failure 400 :invalid_timestamp "Некорректное время измерения.")))
          payload (assoc (select-keys input
                                      [:event_id :district_id :source_id :asset_id :epoch :sequence
                                       :measured_at :value :unit :quality])
                         :organization_id
                         (str oid))]
      (db/with-transaction [tx ds]
        (when-not
          (db/execute-one!
           tx
           ["SELECT a.id FROM assets a JOIN telemetry_sources s ON s.organization_id=a.organization_id AND s.district_id=a.district_id WHERE a.id=? AND a.organization_id=? AND a.district_id=? AND s.source_id=? AND s.enabled"
            asset-id oid district-id (:source_id input)])
          (auth/failure 404 :not_found "Источник или оборудование не найдены."))
        (let [existing (db/execute-one! tx
                                        ["SELECT organization_id,payload FROM outbox WHERE id=?"
                                         event-id])]
          (when (and existing
                     (or (not= oid (:organization-id existing)) (not= payload (:payload existing))))
            (auth/failure 409 :event_conflict "Идентификатор события уже использован."))
          (when-not existing
            (db/write!
             tx
             ["INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload) VALUES (?,?,?,'nats',?,?)"
              event-id oid district-id (str "telemetry." oid "." district-id "." (:source_id input))
              (db/jsonb payload)]))))
      {:event-id event-id :status "accepted"})))

(defn routes
  [ds config]
  (let [decoder (management/decoder config)]
    [["/api/telemetry/sources"
      {:get #(hash-map :status 200 :body (sources ds %))
       :post #(hash-map :status 201 :body (create-source! ds %))}]
     ["/api/integration/telemetry" {:post #(hash-map :status 202 :body (submit! ds decoder %))}]]))
