(ns portal.workflows.process
  "Deterministic workflow code. Domain I/O goes through Activities;
   payload is EDN with schema_version=1, converted to JSON at the boundary."
  (:require [portal.json :as json]
            [portal.workflows.stream-workflow :as stream-workflow])
  (:import [java.time Duration]
           [java.util.function Supplier]
           [io.temporal.workflow DynamicWorkflow DynamicSignalHandler DynamicQueryHandler Workflow
            Functions$Func]
           [io.temporal.activity ActivityOptions LocalActivityOptions]
           [io.temporal.common RetryOptions]
           [io.temporal.failure ApplicationFailure]))

(def supported-types #{"RepairWorkflow" "SwitchingWorkflow" "PlannedOutageWorkflow"})

(def allowed-actions
  {"RepairWorkflow"
   {"assigned" #{"accept" "cancel"} "accepted" #{"report" "cancel"} "reported" #{"close" "cancel"}}
   "SwitchingWorkflow" {"running" #{"confirm_step" "cancel"}}
   "PlannedOutageWorkflow" {"scheduled" #{"activate" "cancel"} "active" #{"complete" "cancel"}}})

(def terminal-states #{"closed" "completed" "cancelled"})

(defn json-input [args] (json/parse-string (.get args 0 String) true))

(defn invalid!
  [message]
  (throw
   (ApplicationFailure/newNonRetryableFailure message "InvalidWorkflowCommand" (object-array []))))

(defn activity-options
  []
  (-> (ActivityOptions/newBuilder)
      (.setStartToCloseTimeout (Duration/ofSeconds 30))
      (.setScheduleToCloseTimeout (Duration/ofDays 7))
      (.setRetryOptions (-> (RetryOptions/newBuilder)
                            (.setInitialInterval (Duration/ofSeconds 1))
                            (.setMaximumInterval (Duration/ofMinutes 1))
                            (.setBackoffCoefficient 2.0)
                            (.build)))
      (.build)))

(defn local-activity-options
  []
  (-> (LocalActivityOptions/newBuilder)
      (.setStartToCloseTimeout (Duration/ofSeconds 30))
      (.setScheduleToCloseTimeout (Duration/ofDays 7))
      (.setRetryOptions (-> (RetryOptions/newBuilder)
                            (.setInitialInterval (Duration/ofSeconds 1))
                            (.setMaximumInterval (Duration/ofMinutes 1))
                            (.setBackoffCoefficient 2.0)
                            (.build)))
      (.build)))

(deftype PortalWorkflow []
  DynamicWorkflow
    (execute [_ args]
      (if (= stream-workflow/workflow-type (.getWorkflowType (Workflow/getInfo)))
        (stream-workflow/execute args)
        (let [input (json-input args)
            workflow-type (.getWorkflowType (Workflow/getInfo))
            workflow-id (.getWorkflowId (Workflow/getInfo))
            pending (atom clojure.lang.PersistentQueue/EMPTY)
            seen (atom #{})
            state (atom "pending")
            ;; Projection/reminder activities are short SQL transactions and
            ;; deduplicate by stable activity_id. Local activities retain their
            ;; result in Temporal history while avoiding a task-queue roundtrip.
            ;; Existing histories keep their original remote activity commands.
            activity (delay
                       (if (= Workflow/DEFAULT_VERSION
                              (Workflow/getVersion "portal-local-projection-v1"
                                                   Workflow/DEFAULT_VERSION 1))
                         (Workflow/newUntypedActivityStub (activity-options))
                         (Workflow/newUntypedLocalActivityStub (local-activity-options))))
            invoke
            (fn [name payload]
              (json/parse-string
               (.execute ^io.temporal.workflow.ActivityStub @activity
                         name String (object-array [(json/generate-string payload)]))
               true))]
        (when-not (and (contains? supported-types workflow-type) (= 1 (:schema_version input)))
          (invalid! "Unsupported workflow type or payload schema"))
        ;; Bump the marker only when the payload shape changes; histories with an older marker
        ;; replay against the new code.
        (Workflow/getVersion "portal-process-v1" Workflow/DEFAULT_VERSION 1)
        (Workflow/registerListener (reify
                                    DynamicSignalHandler
                                      (handle [_ signal args]
                                        (let [command (json-input args)
                                              id (:command_id command)]
                                          (when (and (= "command" signal)
                                                     (string? id)
                                                     (= (:organization_id input)
                                                        (:organization_id command))
                                                     (= (:entity_id input) (:entity_id command))
                                                     (not (contains? @seen id)))
                                            (swap! seen conj id)
                                            (swap! pending conj command))))))
        (Workflow/registerListener (reify
                                    DynamicQueryHandler
                                      (handle [_ query _]
                                        (when (= "state" query)
                                          (json/generate-string
                                           {:status @state :processed_commands (count @seen)})))))
        (reset! state (:status (invoke "project"
                                       (assoc input
                                              :activity_id (str workflow-id "/initial")
                                              :workflow_type workflow-type))))
        (loop [reminder 0]
          (if (contains? terminal-states @state)
            (json/generate-string {:status @state})
            (let [received? (Workflow/await (Duration/ofMinutes 15)
                                            (reify
                                             Supplier
                                               (get [_] (boolean (seq @pending)))))]
              (if received?
                (let [command (peek @pending)]
                  (swap! pending pop)
                  (when-not (contains? (get-in allowed-actions [workflow-type @state] #{})
                                       (:action command))
                    (invalid! "Action is not permitted in the current workflow phase"))
                  (reset! state (:status (invoke "project"
                                                 (assoc command
                                                        :activity_id
                                                        (str workflow-id "/" (:command_id command))
                                                        :workflow_type workflow-type))))
                  (recur reminder))
                (do (invoke "remind"
                            (assoc input
                                   :activity_id (str workflow-id "/reminder/" reminder)
                                   :workflow_type workflow-type
                                   :reminder_count reminder))
                    (recur (inc reminder)))))))))))
