(ns portal.workflows.stream
  "A durable inbox consumed only inside Temporal Activities. No HTTP fast acknowledgement."
  (:require [next.jdbc :as jdbc]
            [next.jdbc.transaction :as transaction]
            [portal.db :as db]
            [portal.domain-support :as domain]
            [portal.json :as json]
            [portal.logging :as log]
            [portal.workflows.client :as client])
  (:import [io.temporal.activity Activity]
           [java.util UUID]
           [java.util.concurrent ConcurrentHashMap LinkedBlockingQueue TimeUnit]))

(def partition-count 16)

(defn stream-id [^UUID organization-id]
  (int (bit-and (dec partition-count) (.getLeastSignificantBits organization-id))))

(defn partitions-ready? [ds]
  (:ready (db/execute-one! ds
            ["SELECT coalesce(bit_or(active_partitions),0)=? AS ready
              FROM workflow_stream_workers WHERE observed_at > now() - interval '6 seconds'"
             (dec (bit-shift-left 1 partition-count))])))

(defn- report-partitions! [{:keys [datasource worker-id queues]}]
  ;; One ephemeral row per dispatcher. A partition can run on any replica.
  (db/write! datasource
    ["WITH expired AS (DELETE FROM workflow_stream_workers
                       WHERE observed_at < now() - interval '1 minute')
      INSERT INTO workflow_stream_workers(worker_id,active_partitions,observed_at)
      VALUES (?, ?, now()) ON CONFLICT (worker_id) DO UPDATE
      SET active_partitions=EXCLUDED.active_partitions,observed_at=EXCLUDED.observed_at"
     worker-id (int (reduce bit-set 0 (.keySet ^ConcurrentHashMap queues)))]))

(def terminal-states #{"closed" "completed" "cancelled"})

(def ready-sql
  "SELECT o.id,o.organization_id FROM outbox o
   WHERE o.destination='stream' AND o.delivered_at IS NULL AND o.available_at<=now()
     AND NOT EXISTS (SELECT 1 FROM outbox earlier
       WHERE earlier.destination='stream' AND earlier.delivered_at IS NULL
         AND earlier.payload->>'workflow_id'=o.payload->>'workflow_id'
         AND (earlier.created_at,earlier.id)<(o.created_at,o.id))
   ORDER BY o.available_at,o.created_at,o.id LIMIT 256")

(defn process-one!
  "The domain projection, journal and inbox acknowledgement share one commit."
  [ds organization-id event-id invoke-domain!]
  (db/with-transaction [tx ds]
    (when-let [row (db/execute-one! tx
                    ["SELECT * FROM outbox o WHERE id=? AND organization_id=?
                       AND destination='stream' AND delivered_at IS NULL
                       AND available_at<=now()
                       AND NOT EXISTS (SELECT 1 FROM outbox earlier
                         WHERE earlier.destination='stream' AND earlier.delivered_at IS NULL
                           AND earlier.payload->>'workflow_id'=o.payload->>'workflow_id'
                           AND (earlier.created_at,earlier.id)<(o.created_at,o.id))
                       FOR UPDATE SKIP LOCKED"
                     event-id organization-id])]
      (let [payload (:payload row)
            wid (:workflow_id payload)
            payload (assoc payload :activity_id
                           (str wid "/" (or (:command_id payload) "initial")))
            _ (when-not (db/execute-one! tx
                          ["SELECT workflow_id FROM workflow_stream_entities
                            WHERE workflow_id=? AND organization_id=? FOR UPDATE" wid organization-id])
                (throw (ex-info "Missing durable workflow stream" {})))
            result (binding [transaction/*nested-tx* :ignore]
                     (log/with-parent (:traceparent payload)
                       #(invoke-domain! tx payload "project")))]
        (when-not (string? (:status result))
          (throw (ex-info "Projection returned no state" {})))
        (db/write! tx
          ["UPDATE workflow_stream_entities SET terminal=?,next_reminder_at=now()+interval '15 minutes'
            WHERE workflow_id=? AND organization_id=?"
           (contains? terminal-states (:status result)) wid organization-id])
        (db/write! tx
          ["UPDATE outbox SET delivered_at=now(),attempts=attempts+1,last_error_code=NULL WHERE id=?"
           event-id])
        true))))

(defn retry-one! [ds organization-id event-id]
  (db/write! ds
    ["UPDATE outbox SET attempts=attempts+1,last_error_code='projection_failed',
        available_at=now()+(LEAST(60,power(2,LEAST(6,attempts))) * interval '1 second')
      WHERE id=? AND organization_id=? AND destination='stream' AND delivered_at IS NULL"
     event-id organization-id]))

(defn remind-one!
  [ds organization-id workflow-id invoke-domain!]
  (db/with-transaction [tx ds]
    (when-let [row (db/execute-one! tx
                    ["SELECT * FROM workflow_stream_entities WHERE organization_id=? AND workflow_id=?
                      AND NOT terminal AND next_reminder_at<=now() FOR UPDATE SKIP LOCKED"
                     organization-id workflow-id])]
      (let [payload (assoc (:payload row)
                           :activity_id (str workflow-id "/reminder/" (:reminder-sequence row))
                           :reminder_count (:reminder-sequence row))
            result (binding [transaction/*nested-tx* :ignore]
                     (invoke-domain! tx payload "remind"))]
        (db/write! tx
          ["UPDATE workflow_stream_entities SET reminder_sequence=reminder_sequence+1,
            next_reminder_at=now()+interval '15 minutes',terminal=? WHERE workflow_id=?"
           (contains? terminal-states (:status result)) workflow-id])
        true))))

(defn- offer! [entry row]
  (locking entry
    (when (and @(:open entry) (not (contains? @(:queued entry) (:id row))))
      (swap! (:queued entry) conj (:id row))
      (.offer ^LinkedBlockingQueue (:queue entry) row))))

(defn run-activity!
  [state partition invoke-domain!]
  (let [partition (int partition)
        entry {:queue (LinkedBlockingQueue.) :queued (atom #{}) :open (atom true)}
        ^ConcurrentHashMap queues (:queues state)
        context (Activity/getExecutionContext)
        ds (:datasource state)]
    ;; Sixteen stable partitions bound threads independently of organization count.
    ;; A timed-out attempt can overlap its retry: row locks and atomic inbox ACKs
    ;; fence its writes; identity-checked removal cannot delete the new attempt.
    (.put queues partition entry)
    (try
      (loop [last-heartbeat 0 last-maintenance 0]
        (when @(:closed state) (throw (InterruptedException. "Worker is stopping")))
        (let [now (System/nanoTime)
              heartbeat? (>= (- now last-heartbeat) 1000000000)
              maintenance? (>= (- now last-maintenance) 1000000000)]
          (when heartbeat? (.heartbeat context nil))
          (when maintenance?
            (doseq [row (db/execute! ds
                         ["SELECT workflow_id,organization_id FROM workflow_stream_entities WHERE stream_id=?
                           AND NOT terminal AND next_reminder_at<=now() ORDER BY next_reminder_at LIMIT 32" partition])]
              (remind-one! ds (:organization-id row) (:workflow-id row) invoke-domain!)))
          (when-let [row (.poll ^LinkedBlockingQueue (:queue entry) 1000 TimeUnit/MILLISECONDS)]
            (try (process-one! ds (:organization-id row) (:id row) invoke-domain!)
                 (catch InterruptedException e (throw e))
                 (catch Exception _ (retry-one! ds (:organization-id row) (:id row)))
                 (finally (swap! (:queued entry) disj (:id row)))))
          (recur (if heartbeat? now last-heartbeat)
                 (if maintenance? now last-maintenance))))
      (finally
        (locking entry (reset! (:open entry) false))
        (.remove queues partition entry)))))

(defn state [ds workflow-client config]
  {:datasource ds :client workflow-client :config config
   :worker-id (UUID/randomUUID) :stream-mode? (domain/stream-workflows?)
   :queues (ConcurrentHashMap.) :starting (ConcurrentHashMap.) :closed (atom false)})

(defn- ensure-running! [state partition]
  (when-not (.containsKey ^ConcurrentHashMap (:queues state) partition)
    (let [^ConcurrentHashMap starting (:starting state)
          now (System/nanoTime)
          previous (.get starting partition)]
      (when (or (nil? previous) (>= (- now (long previous)) 1000000000))
        (.put starting partition now)
        (client/start-stream! (:client state) (:config state) partition)))))

(defn start-dispatcher! [state]
  (let [thread
        (Thread.
          (fn []
            (try
              (loop [last-sweep 0 last-report 0]
                (when-not @(:closed state)
                  (let [now (System/nanoTime)
                        report? (and (:stream-mode? state) (>= (- now last-report) 1000000000))
                        sweep? (>= (- now last-sweep) 5000000000)]
                    (try
                      (doseq [row (db/execute! (:datasource state) [ready-sql])]
                        (if-let [entry (.get ^ConcurrentHashMap (:queues state) (stream-id (:organization-id row)))]
                          (offer! entry row)
                          (ensure-running! state (stream-id (:organization-id row)))))
                      ;; A new organization can map to any partition. In legacy
                      ;; mode only existing nonterminal streams need reminders.
                      (when sweep?
                        (.clear ^ConcurrentHashMap (:starting state))
                        (if (:stream-mode? state)
                          (doseq [partition (range partition-count)]
                            (ensure-running! state (int partition)))
                          (doseq [row (db/execute! (:datasource state)
                                       ["SELECT DISTINCT stream_id FROM workflow_stream_entities WHERE NOT terminal"])]
                            (ensure-running! state (int (:stream-id row))))))
                      (when report? (report-partitions! state))
                      (catch InterruptedException e (throw e))
                      (catch Exception _ (Thread/sleep 250)))
                    (Thread/sleep 20)
                    (recur (if sweep? now last-sweep) (if report? now last-report)))))
              (catch InterruptedException _ nil)
              (finally
                (when (:stream-mode? state)
                  (try (db/write! (:datasource state)
                         ["DELETE FROM workflow_stream_workers WHERE worker_id=?" (:worker-id state)])
                       ;; An unreachable database also expires the heartbeat.
                       (catch Exception _ nil))))))
          "portal-stream-dispatcher")]
    (.setDaemon thread true)
    (.start thread)
    (assoc state :thread thread)))

(defn stop-dispatcher! [state]
  (reset! (:closed state) true)
  (when-let [^Thread thread (:thread state)]
    (.interrupt thread)
    (.join thread 2000)))
