(ns portal.health
  (:require [portal.db :as db]
            [portal.domain-support :as domain]
            [portal.messaging.nats :as nats]
            [portal.files.service :as files]
            [portal.logging :as log]
            [portal.workflows.client :as temporal]
            [portal.workflows.stream :as stream])
  (:import [io.temporal.api.workflowservice.v1 DescribeTaskQueueRequest]
           [io.temporal.api.taskqueue.v1 TaskQueue]
           [io.temporal.api.enums.v1 TaskQueueType]
           [java.time Instant]))

(def refresh-ms 5000)
(def max-age-ns (* 30 1000 1000 1000))
(def unavailable (zipmap [:postgres :telemetry-history :bootstrap :garage :nats :temporal-worker]
                         (repeat false)))

(defn nats-ready?
  [config]
  (try (with-open [connection (nats/connect config "health")]
         (let [streams (set (.getStreamNames (.jetStreamManagement connection)))]
           (every? streams ["TELEMETRY" "DOMAIN_EVENTS" "FAILED_MESSAGES"])))
       (catch Exception _ false)))

(defn worker-ready?
  [config]
  (let [service (temporal/service config)]
    (try (let [request (-> (DescribeTaskQueueRequest/newBuilder)
                           (.setNamespace (or (:temporal-namespace config) "portal"))
                           (.setTaskQueue (-> (TaskQueue/newBuilder)
                                              (.setName (or (:temporal-task-queue config)
                                                            "portal-processes"))
                                              (.build)))
                           (.setTaskQueueType TaskQueueType/TASK_QUEUE_TYPE_WORKFLOW)
                           (.build))
               result (.describeTaskQueue (.blockingStub service) request)
               threshold (- (.getEpochSecond (Instant/now)) 90)]
           (boolean (some #(>= (.getSeconds (.getLastAccessTime %)) threshold)
                          (.getPollersList result))))
         (catch Exception _ false)
         (finally (.shutdown service)))))

(defn refresh!
  "Only the runtime initialization/monitor thread performs network probes."
  [ds config]
  (let [cache (:readiness config)
        {:keys [at closed?]} @cache]
    (when (and (not closed?) (or (nil? at) (>= (- (System/nanoTime) at) (* 1000000 refresh-ms))))
      (let [dependencies
            (try
              {:postgres (db/healthy? ds)
               :telemetry-history (boolean (and (:telemetry-datasource config)
                                                (db/healthy? (:telemetry-datasource config))))
               :bootstrap (try (boolean (db/execute-one!
                                         ds ["SELECT phase FROM bootstrap_state WHERE phase='infrastructure-ready'"]))
                               (catch Exception _ false))
               :garage (and (files/healthy? config)
                            (try (files/ensure-key! ds config)
                                 (catch Exception e
                                   (log/log! {:level "ERROR" :event "attachment_key_verification_failed"
                                              :error_code (or (:code (ex-data e)) :verification-unavailable)})
                                   false)))
               :nats (nats-ready? config)
               :temporal-worker (and (worker-ready? config)
                                     (or (not (domain/stream-workflows?))
                                         (try (stream/partitions-ready? ds)
                                              (catch Exception _ false))))}
              (catch Exception _ unavailable))]
        (swap! cache assoc :at (System/nanoTime) :dependencies dependencies)))))

(defn check
  [_ds config]
  (let [{:keys [dependencies at]} @(:readiness config)
        dependencies (if (and at (< (- (System/nanoTime) at) max-age-ns)) dependencies unavailable)
        ready? (every? true? (vals dependencies))]
    {:status (if ready? 200 503)
     :body {:status (if ready? "ready" "degraded")
            :dependencies
            (into {} (map (fn [[k ok]] [k (if ok "ready" "unavailable")])) dependencies)}}))
