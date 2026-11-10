(ns portal.messaging.outbox
  (:refer-clojure :exclude [run!])
  (:require [cheshire.core :as json]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.messaging.nats :as nats]))

(defn dispatch-one! [ds config connection-state]
  ;; Keep the claim until the remote acks; a crash before COMMIT redelivers the row,
  ;; so the event id is regenerated to stay unique.
  (jdbc/with-transaction [tx ds]
    (when-let [row (db/execute-one! tx ["SELECT * FROM outbox WHERE delivered_at IS NULL AND available_at <= now()
                                        ORDER BY (destination='temporal') DESC,created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED"])]
      (let [result (try
                     (log/with-parent (get-in row [:payload :traceparent])
                       #(case (:destination row)
                          "nats" (let [connection (or @connection-state
                                                      (let [connection (nats/connect config "outbox")]
                                                        (reset! connection-state connection) connection))]
                                   (nats/publish! connection (:subject row) (:id row) (:payload row)))
                          "temporal" ((requiring-resolve 'portal.workflows.client/deliver!) config row)))
                     {:ok true}
                     (catch Exception _ {:ok false}))]
        (if (:ok result)
          (db/execute! tx ["UPDATE outbox SET delivered_at=now(), attempts=attempts+1, last_error_code=NULL WHERE id=?" (:id row)])
          (db/execute! tx ["UPDATE outbox SET attempts=attempts+1,last_error_code='delivery_failed',
                            available_at=now()+(? * interval '1 second') WHERE id=?"
                           (min 60 (long (Math/pow 2 (min 6 (:attempts row))))) (:id row)]))
        true))))

(defn run! [config _]
  (with-open [ds (db/datasource config)]
    (let [connection-state (atom nil)]
      (try
        (loop []
          (try
            (when-not (dispatch-one! ds config connection-state) (Thread/sleep 200))
            (catch InterruptedException e (throw e))
            (catch Exception _
              (log/log! {:service "outbox" :event "reconnect" :error_code "dependency_unavailable"})
              (Thread/sleep 1000)))
          (recur))
        (finally (when-let [connection @connection-state] (.close connection)))))))
