(ns portal.workflows.stream-workflow
  "Temporal supervises the durable partitioned command inbox through a heartbeating Activity."
  (:require [portal.json :as json])
  (:import [io.temporal.workflow Workflow DynamicQueryHandler]
           [io.temporal.activity ActivityOptions ActivityCancellationType]
           [io.temporal.common RetryOptions]
           [java.time Duration]))

(def workflow-type "CommandStreamWorkflow")

(defn execute [args]
  (let [input (.get args 0 String)
        options (-> (ActivityOptions/newBuilder)
                    (.setStartToCloseTimeout (Duration/ofDays 7))
                    (.setHeartbeatTimeout (Duration/ofSeconds 15))
                    (.setCancellationType ActivityCancellationType/WAIT_CANCELLATION_COMPLETED)
                    (.setRetryOptions (-> (RetryOptions/newBuilder)
                                         (.setInitialInterval (Duration/ofSeconds 1))
                                         (.setMaximumInterval (Duration/ofSeconds 30))
                                         (.build)))
                    (.build))
        activity (Workflow/newUntypedActivityStub options)]
    (Workflow/registerListener
      (reify DynamicQueryHandler
        (handle [_ query _]
          (when (= query "state") (json/generate-string {:status "running"})))))
    (.execute activity "run-stream" String (object-array [input]))))
