(ns portal.messaging.audit-delivery
  "Leased delivery of immutable audit events. No database connection is held
   while waiting for the broker. A stale publisher cannot acknowledge a new lease."
  (:require [clojure.string :as str]
            [portal.db :as db]
            [portal.messaging.nats :as nats])
  (:import [java.util UUID]))

(defn claim!
  [ds token]
  ;; The UPDATE commits before returning to the publisher. available_at doubles
  ;; as the lease deadline so the ready index also handles abandoned claims.
  (db/execute! ds
    ["WITH ready AS (
        SELECT id FROM audit_deliveries WHERE delivered_at IS NULL AND available_at<=now()
        ORDER BY available_at,id LIMIT 128 FOR UPDATE SKIP LOCKED
      ), claimed AS (
        UPDATE audit_deliveries d SET claim_token=?,attempts=attempts+1,
          available_at=now()+interval '15 seconds'
        FROM ready WHERE d.id=ready.id RETURNING d.id,d.traceparent
      ) SELECT c.id,c.traceparent,a.organization_id,a.district_id,a.entity_type,a.entity_id,a.action
          FROM claimed c JOIN audit a ON a.id=c.id" token]))

(defn publication [row]
  (let [{:keys [id organization-id district-id entity-type entity-id action traceparent]} row]
    {:id id
     :subject (str "events." organization-id "." (or district-id "all") "." entity-type "." action)
     :payload {:event_id (str id) :organization_id (str organization-id)
               :district_id (some-> district-id str) :entity_type entity-type
               :entity_id (str entity-id) :action action :traceparent traceparent}}))

(defn finish!
  [ds token ids delivered?]
  (when (seq ids)
    (db/execute! ds
      (into [(str "UPDATE audit_deliveries SET claim_token=NULL,"
                  (if delivered?
                    "delivered_at=now(),last_error_code=NULL"
                    "last_error_code='delivery_failed',available_at=now()+
                       (LEAST(60,power(2,LEAST(6,attempts-1))) * interval '1 second')")
                  " WHERE claim_token=? AND delivered_at IS NULL AND id IN ("
                  (str/join "," (repeat (count ids) "?")) ")") token] ids))))

(defn dispatch-batch!
  [ds config connection-state]
  (let [token (UUID/randomUUID)
        rows (claim! ds token)]
    (when (seq rows)
      (let [results (try (nats/publish-batch! (nats/connection! connection-state config "outbox")
                                             (mapv publication rows))
                         (catch InterruptedException e (throw e))
                         (catch Exception _ nil))
            outcomes (group-by second (map-indexed (fn [i row] [(:id row) (true? (get results i))]) rows))
            delivered (mapv first (get outcomes true))
            failed (mapv first (get outcomes false))]
        ;; A crash after remote ACK leaves the same immutable event ID for retry.
        ;; Each UPDATE is token-fenced; neither outcome can overwrite a newer claim.
        (finish! ds token delivered true)
        (finish! ds token failed false)
        (if (seq delivered) true :retry)))))
