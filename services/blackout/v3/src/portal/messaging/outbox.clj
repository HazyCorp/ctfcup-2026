(ns portal.messaging.outbox
  (:refer-clojure :exclude [run!])
  (:require [portal.json :as json]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.messaging.nats :as nats]
            [portal.messaging.audit-delivery :as audit-delivery]
            [portal.workflows.client :as temporal])
  (:import [java.util.concurrent Executors ThreadFactory]))

(defn dispatch-one!
  [ds config connection-state]
  ;; Keep the claim until the remote ACK. Retries retain the event ID so consumers
  ;; can deduplicate a delivery interrupted between the remote ACK and COMMIT.
  (jdbc/with-transaction [tx ds]
    (when-let
      [row
       (db/execute-one!
        tx
        (if (:outbox-temporal-only? config)
          ["SELECT * FROM outbox WHERE delivered_at IS NULL AND available_at <= now()
             AND destination='temporal'
             AND NOT EXISTS (
               SELECT 1 FROM outbox earlier
               WHERE earlier.destination='temporal' AND earlier.delivered_at IS NULL
                 AND earlier.payload->>'workflow_id'=outbox.payload->>'workflow_id'
                 AND (earlier.created_at,earlier.id)<(outbox.created_at,outbox.id))
             ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED"]
          ["SELECT * FROM outbox WHERE delivered_at IS NULL AND available_at <= now()
             AND destination IN ('nats','temporal')
             ORDER BY (destination='temporal') DESC,created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED"]))]
      (let [result
            (try (log/with-parent
                  (get-in row [:payload :traceparent])
                  #(case (:destination row)
                     "nats" (let [connection (or @connection-state
                                                 (let [connection (nats/connect config "outbox")]
                                                   (reset! connection-state connection)
                                                   connection))]
                              (nats/publish! connection (:subject row) (:id row) (:payload row)))
                     "temporal" ((requiring-resolve 'portal.workflows.client/deliver!) config row)))
                 {:ok true}
                 (catch Exception _ {:ok false}))]
        (if (:ok result)
          (db/execute!
           tx
           ["UPDATE outbox SET delivered_at=now(), attempts=attempts+1, last_error_code=NULL WHERE id=?"
            (:id row)])
          (db/execute!
           tx
           ["UPDATE outbox SET attempts=attempts+1,last_error_code='delivery_failed',
                            available_at=now()+(? * interval '1 second') WHERE id=?"
            (min 60 (long (Math/pow 2 (min 6 (:attempts row))))) (:id row)]))
        true))))

(defn dispatch-batch!
  [ds config connection-state]
  (jdbc/with-transaction [tx ds]
    (let [rows (db/execute!
                tx
                (if-let [prefix (:outbox-subject-prefix config)]
                  ["SELECT * FROM outbox WHERE delivered_at IS NULL AND available_at <= now()
                     AND destination='nats' AND split_part(subject,'.',1)=?
                     ORDER BY available_at,created_at,id LIMIT 64 FOR UPDATE SKIP LOCKED" prefix]
                  ["SELECT * FROM outbox WHERE delivered_at IS NULL AND available_at <= now()
                     AND destination='nats' ORDER BY available_at,created_at,id LIMIT 64 FOR UPDATE SKIP LOCKED"]))]
      (when (seq rows)
        (let [connection (or @connection-state
                             (locking connection-state
                               (or @connection-state
                                   (let [connection (nats/connect config "outbox")]
                                     (reset! connection-state connection)
                                     connection))))
              delivered (nats/publish-batch! connection rows)
              groups (group-by second (map vector rows delivered))
              ids (mapv (comp :id first) (get groups true))]
          (when (seq ids)
            (db/execute! tx
                         (into [(str "UPDATE outbox SET delivered_at=now(),attempts=attempts+1,
                                      last_error_code=NULL WHERE id IN ("
                                     (str/join "," (repeat (count ids) "?")) ")")]
                               ids)))
          (when-let [failed (seq (get groups false))]
            ;; Each row retains its own retry count and exponential backoff,
            ;; but a full/unavailable stream costs one SQL update per batch.
            (let [ids (mapv (comp :id first) failed)]
              (db/execute! tx
                (into [(str "UPDATE outbox SET attempts=attempts+1,last_error_code='delivery_failed',
                            available_at=now()+(LEAST(60,power(2,LEAST(6,attempts))) * interval '1 second')
                            WHERE id IN (" (str/join "," (repeat (count ids) "?")) ")")]
                      ids))))
          (if (seq ids) true :retry))))))

(defn- dispatch-loop!
  [deliver]
  (loop [failures 0 idle-delay-ms 20]
    (let [result (try (deliver)
                     (catch InterruptedException e (throw e))
                     (catch Exception _
                       (log/log! {:service "outbox" :event "reconnect" :error_code "dependency_unavailable"})
                       :retry))
          failed? (= :retry result)]
      (cond failed? (Thread/sleep (long (* 1000 (min 60 (Math/pow 2 (min 6 failures))))))
            (not result) (Thread/sleep (long idle-delay-ms)))
      ;; Legacy queues can stay empty for hours. Resume polling immediately
      ;; after a delivery and keep the broker failure backoff independent.
      (recur (if failed? (inc failures) 0)
             (if result 20 (min 160 (* 2 idle-delay-ms)))))))

(defn run!
  [config _]
  (with-open [ds (db/datasource config)]
    (let [connection-state (atom nil)
          service (temporal/service config)
          ;; Audit delivery releases its DB connection before broker I/O. Four
          ;; legacy Temporal publishers and the other NATS publishers share the
          ;; bounded pool. A full DOMAIN_EVENTS stream backs off
          ;; globally instead of retrying every queued row, without stalling telemetry.
          publishers (Executors/newFixedThreadPool
                       7
                       (reify ThreadFactory
                         (newThread [_ task]
                           (doto (Thread. task "outbox-publisher") (.setDaemon true)))))
          config (assoc config
                        :outbox-temporal-only? true
                        :outbox-temporal-service service
                        :outbox-temporal-client (temporal/client service config))]
      (try
        (dotimes [_ 4]
          (.submit publishers
                   ^Runnable (reify Runnable
                               (run [_]
                                 (dispatch-loop! #(dispatch-one! ds config connection-state))))))
        (doseq [prefix ["events" "failed"]]
          (.submit publishers
                   ^Runnable (reify Runnable
                               (run [_]
                                 (dispatch-loop!
                                   #(dispatch-batch! ds (assoc config :outbox-subject-prefix prefix) connection-state))))))
        (.submit publishers
          ^Runnable (reify Runnable
                      (run [_]
                        (dispatch-loop! #(audit-delivery/dispatch-batch! ds config connection-state)))))
        (dispatch-loop!
          #(dispatch-batch! ds (assoc config :outbox-subject-prefix "telemetry") connection-state))
           (finally
             (.shutdownNow publishers)
             (.shutdown service)
             (when-let [connection @connection-state] (.close connection)))))))
