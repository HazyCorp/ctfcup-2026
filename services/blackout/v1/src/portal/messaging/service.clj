(ns portal.messaging.service
  (:require [portal.json :as json]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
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

(defn replay!
  [ds request]
  (db/with-transaction [tx ds]
    (let [member (context! tx request)
          row (d/entity! tx member "failed_messages" (get-in request [:path-params :id]) true)
          payload
          (or (get-in request [:body-params :payload])
              (try (json/parse-string
                    (String. (.decode (Base64/getDecoder) ^String (:payload-base64 row)) "UTF-8")
                    true)
                   (catch Exception _
                     (d/fail! 400
                              :invalid-payload
                              "Для некорректного сообщения передайте исправленный payload"))))
          oid (:organization-id member)
          did (d/uuid (:district_id payload))]
      (org/require-district! tx member did)
      (when-not (and (= (str oid) (:organization_id payload))
                     (= (:subject row) (str "telemetry." oid "." did "." (:source_id payload))))
        (d/fail! 403 :forbidden "Повторная отправка не может менять организацию или источник"))
      (db/write!
       tx
       ["INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload) VALUES (?,?,?,'nats',?,?)"
        (UUID/randomUUID) oid did (:subject row) (db/jsonb payload)])
      (db/write! tx
                   ["UPDATE failed_messages SET replayed_at=now(),replayed_by=? WHERE id=?"
                    (:user-id member) (:id row)])
      (d/audit-event! tx member did "failed_message" (:id row) "replayed" {})
      {:status 202 :body {:status "pending"}})))

(defn routes
  [ds _]
  [["/api/failed-messages" {:get #(list! ds %)}]
   ["/api/failed-messages/:id/replay" {:post #(replay! ds %)}]])
