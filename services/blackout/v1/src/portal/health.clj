(ns portal.health
  (:require [portal.db :as db]
            [portal.domain-support :as domain]
            [portal.messaging.nats :as nats]
            [portal.files.service :as files]
            [portal.workflows.client :as temporal]
            [portal.workflows.stream :as stream])
  (:import [io.temporal.api.workflowservice.v1 DescribeTaskQueueRequest]
           [io.temporal.api.taskqueue.v1 TaskQueue]
           [io.temporal.api.enums.v1 TaskQueueType]
           [java.time Instant]))

(defonce cache (atom {:at 0 :dependencies {}}))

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

(defn check
  [ds config]
  (let [now (System/currentTimeMillis)]
    (locking cache
     ;; One caller refreshes dependencies; concurrent CHECKs reuse its result.
     (when (> (- now (:at @cache)) 5000)
      (let [dependencies
            {:postgres (db/healthy? ds)
             :telemetry-history (boolean (and (:telemetry-datasource config)
                                              (db/healthy? (:telemetry-datasource config))))
             :bootstrap
             (try (boolean
                   (db/execute-one!
                    ds
                    ["SELECT phase FROM bootstrap_state WHERE phase='infrastructure-ready'"]))
                  (catch Exception _ false))
             :garage (files/healthy? config)
             :nats (nats-ready? config)
             :temporal-worker (and (worker-ready? config)
                                   (or (not (domain/stream-workflows?))
                                       (try (stream/partitions-ready? ds)
                                            (catch Exception _ false))))}]
        (reset! cache {:at (System/currentTimeMillis) :dependencies dependencies}))))
    (let [dependencies (:dependencies @cache)
          ready? (every? true? (vals dependencies))]
      {:status (if ready? 200 503)
       :body {:status (if ready? "ready" "degraded")
              :dependencies
              (into {} (map (fn [[k ok]] [k (if ok "ready" "unavailable")])) dependencies)}})))
