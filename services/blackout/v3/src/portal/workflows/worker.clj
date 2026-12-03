(ns portal.workflows.worker
  (:refer-clojure :exclude [run!])
  (:require [portal.json :as json]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.workflows.client :as client]
            [portal.workflows.stream :as stream]
            [portal.workflows.process :as process])
  (:import [io.temporal.worker WorkerFactory WorkerOptions]
           [io.temporal.activity DynamicActivity Activity]
           [io.temporal.workflow DynamicWorkflow Functions$Func]
           [io.temporal.failure ApplicationFailure]
           [java.util.concurrent TimeUnit]))

(def services
  {"RepairWorkflow" 'portal.workorders.service
   "SwitchingWorkflow" 'portal.switching.service
   "PlannedOutageWorkflow" 'portal.workorders.planned})

(defn invoke-domain!
  [ds payload action]
  (let [namespace (get services (:workflow_type payload))
        function (case action
                   "project" 'apply-workflow-projection!
                   "remind" 'remind!
                   nil)]
    (when-not (and namespace function)
      (throw (ApplicationFailure/newNonRetryableFailure "Unknown activity"
                                                        "InvalidActivity"
                                                        (object-array []))))
    ((requiring-resolve (symbol (str namespace) (name function))) ds payload)))

(defn activities
  ([ds] (activities ds nil))
  ([ds stream-state]
  (reify
   DynamicActivity
     (execute [_ args]
       (let [payload (process/json-input args)
             action (.getActivityType (.getInfo (Activity/getExecutionContext)))
             result (when-not (= action "run-stream")
                      (log/with-parent (:traceparent payload) #(invoke-domain! ds payload action)))]
         ;; Keep payloads small; UUIDs are converted to strings before they hit the wire so
         ;; Temporal never sees a Clojure class.
         (if (= action "run-stream")
           (stream/run-activity! stream-state (:stream_id payload) invoke-domain!)
           (json/generate-string {:status (:status result) :version (:version result)})))))))

(defn register!
  [worker activity-implementation]
  (.registerWorkflowImplementationFactory worker
                                          DynamicWorkflow
                                          (reify
                                           Functions$Func
                                             (apply [_]
                                               (portal.workflows.process.PortalWorkflow.))))
  (.registerActivitiesImplementations worker (object-array [activity-implementation]))
  worker)

(defn start!
  [config]
  (let [ds (db/datasource config)
        service (client/service config)
        client (client/client service config)
        stream-state (stream/state ds client config)
        factory (WorkerFactory/newInstance client)
        options (-> (WorkerOptions/newBuilder)
                    (.setMaxConcurrentActivityExecutionSize 24)
                    (.setMaxConcurrentLocalActivityExecutionSize 8)
                    (.setMaxConcurrentWorkflowTaskExecutionSize 8)
                    (.setMaxConcurrentWorkflowTaskPollers 2)
                    (.setMaxConcurrentActivityTaskPollers 2)
                    (.build))
        worker (.newWorker factory (or (:temporal-task-queue config) "portal-processes") options)]
    (register! worker (activities ds stream-state))
    (.start factory)
    {:factory factory :service service :datasource ds
     :stream (stream/start-dispatcher! stream-state)}))

(defn stop!
  [{:keys [factory service datasource stream]}]
  (stream/stop-dispatcher! stream)
  (.shutdown factory)
  (.awaitTermination factory 10 TimeUnit/SECONDS)
  (.shutdown service)
  (.close datasource))

(defn run!
  [config _]
  (let [runtime (start! config)
        finished (promise)]
    (.addShutdownHook (Runtime/getRuntime) (Thread. #(do (stop! runtime) (deliver finished true))))
    (log/log! {:event "worker_started" :task_queue (:temporal-task-queue config)})
    @finished))
