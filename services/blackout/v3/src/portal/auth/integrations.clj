(ns portal.auth.integrations
  (:require [portal.db :as db]
            [portal.auth :as auth]
            [portal.auth.management :as management]
            [portal.domain-support :as domain]
            [portal.organizations.service :as org]
            [portal.telemetry.packet :as packet])
  (:import [java.util UUID]))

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
        oid (:organization-id machine)
        payload (packet/measurement! oid (:body-params request))
        event-id (org/uuid (:event_id payload))
        district-id (org/uuid (:district_id payload))]
    (when (packet/simulator-source? oid (:source_id payload))
      (auth/failure 403 :forbidden "Источник принадлежит системному симулятору."))
    (db/with-transaction [tx ds]
      (packet/require-source! tx oid payload)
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
            event-id oid district-id (str "telemetry." oid "." district-id "." (:source_id payload))
            (db/jsonb payload)]))))
    {:event-id event-id :status "accepted"}))

(defn routes
  [ds config]
  (let [decoder (management/decoder config)]
    [["/api/telemetry/sources"
      {:get #(hash-map :status 200 :body (sources ds %))
       :post #(hash-map :status 201 :body (create-source! ds %))}]
     ["/api/integration/telemetry" {:post #(hash-map :status 202 :body (submit! ds decoder %))}]]))
