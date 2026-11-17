(ns portal.messaging.service
  (:require [portal.json :as json]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.telemetry.packet :as packet])
  (:import (java.util UUID Base64)))

(defn- context!
  [ds request]
  (let [member (d/context! ds request)]
    (org/require-role! member #{"org_admin"})
    member))

(defn list!
  [ds request]
  (let [member (context! ds request)]
    {:status 200 :body {:items (d/list-entities ds member "failed_messages")}}))

(defn- original-id [value]
  (when (string? value)
    (try (UUID/fromString value)
         (catch IllegalArgumentException _ nil))))

(defn replay!
  [ds request]
  (db/with-transaction [tx ds]
    (let [member (context! tx request)
          row (d/entity! tx member "failed_messages" (get-in request [:path-params :id]) true)
          original (try (json/parse-string
                         (String. (.decode (Base64/getDecoder) ^String (:payload-base-64 row)) "UTF-8")
                         true)
                        (catch Exception _ nil))
          input (or (get-in request [:body-params :payload]) original)
          event-id (original-id (:event_id original))
          asset-id (original-id (:asset_id original))
          oid (:organization-id member)
          ;; A broken original can still be repaired. All repairs of this DLQ row
          ;; receive the same event ID even when its original JSON was unreadable.
          input (if (and (map? input) (nil? event-id)) (assoc input :event_id (str (:id row))) input)
          measurement (packet/measurement! oid input)
          did (d/uuid (:district_id measurement))]
      (org/require-district! tx member did)
      (when-not (and (= (:district-id row) did)
                     (= (:subject row) (str "telemetry." oid "." did "." (:source_id measurement)))
                     (or (nil? event-id) (= event-id (d/uuid (:event_id measurement))))
                     (or (nil? asset-id) (= asset-id (d/uuid (:asset_id measurement)))))
        (d/fail! 403 :forbidden "Повторная отправка не может менять идентичность события"))
      (packet/require-source! tx oid measurement)
      (let [payload (if (and (= original input) (packet/simulator-incident? tx original))
                      original
                      measurement)]
        (db/write!
         tx
         ["INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload) VALUES (?,?,?,'nats',?,?)"
          (UUID/randomUUID) oid did (:subject row) (db/jsonb payload)]))
      (db/write! tx
                   ["UPDATE failed_messages SET replayed_at=now(),replayed_by=? WHERE id=?"
                    (:user-id member) (:id row)])
      (d/audit-event! tx member did "failed_message" (:id row) "replayed" {})
      {:status 202 :body {:status "pending"}})))

(defn routes
  [ds _]
  [["/api/failed-messages" {:get #(list! ds %)}]
   ["/api/failed-messages/:id/replay" {:post #(replay! ds %)}]])
