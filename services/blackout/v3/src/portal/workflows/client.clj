(ns portal.workflows.client
  (:require [portal.json :as json])
  (:import [java.time Duration]
           [io.grpc StatusRuntimeException Status$Code]
           [io.temporal.serviceclient WorkflowServiceStubs WorkflowServiceStubsOptions]
           [io.temporal.client WorkflowClient WorkflowClientOptions WorkflowOptions
            WorkflowExecutionAlreadyStarted]
           [io.temporal.api.enums.v1 WorkflowIdReusePolicy WorkflowIdConflictPolicy]
           [io.temporal.api.workflowservice.v1 RegisterNamespaceRequest DescribeNamespaceRequest]
           [com.google.protobuf Duration$Builder]))

(defn service
  [config]
  (WorkflowServiceStubs/newServiceStubs (-> (WorkflowServiceStubsOptions/newBuilder)
                                            (.setTarget (:temporal-address config))
                                            (.setRpcTimeout (Duration/ofSeconds 10))
                                            (.build))))

(defn client
  [service config]
  (WorkflowClient/newInstance service
                              (-> (WorkflowClientOptions/newBuilder)
                                  (.setNamespace (or (:temporal-namespace config) "portal"))
                                  (.build))))

(defn ensure-namespace!
  [config]
  (let [service (service config)
        name (or (:temporal-namespace config) "portal")]
    (try (let [stub (.blockingStub service)]
           (try (.describeNamespace stub
                                    (-> (DescribeNamespaceRequest/newBuilder)
                                        (.setNamespace name)
                                        (.build)))
                (catch StatusRuntimeException e
                  (if (= Status$Code/NOT_FOUND (.getCode (.getStatus e)))
                    (try (.registerNamespace stub
                                             (-> (RegisterNamespaceRequest/newBuilder)
                                                 (.setNamespace name)
                                                 (.setWorkflowExecutionRetentionPeriod
                                                  (-> (com.google.protobuf.Duration/newBuilder)
                                                      (.setSeconds 604800)
                                                      (.build)))
                                                 (.build)))
                         (catch StatusRuntimeException registration
                           (when-not (= Status$Code/ALREADY_EXISTS
                                        (.getCode (.getStatus registration)))
                             (throw registration))))
                    (throw e)))))
         {:namespace name}
         (finally (.shutdown service)))))

(defn start-stream!
  [workflow-client config stream-id]
  (let [options (-> (WorkflowOptions/newBuilder)
                    (.setWorkflowId (str "portal-stream/v1/" stream-id))
                    (.setTaskQueue (or (:temporal-task-queue config) "portal-processes"))
                    (.setWorkflowIdReusePolicy
                      WorkflowIdReusePolicy/WORKFLOW_ID_REUSE_POLICY_ALLOW_DUPLICATE)
                    (.setWorkflowIdConflictPolicy
                      WorkflowIdConflictPolicy/WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                    (.build))
        stub (.newUntypedWorkflowStub ^WorkflowClient workflow-client
                                     "CommandStreamWorkflow" options)]
    (try (.start stub (object-array [(json/generate-string
                                      {:stream_id stream-id :schema_version 1})]))
         (catch WorkflowExecutionAlreadyStarted _ nil))))

(defn deliver!
  "Deliver an outbox command. Returning means the message was handed to the SDK;
   duplicate starts are rejected by the workflow id check."
  [config row]
  (let [payload (:payload row)
        workflow-id (:workflow_id payload)
        workflow-type (:workflow_type payload)
        service (or (:outbox-temporal-service config) (service config))]
    (when-not (and (string? workflow-id)
                   (contains? #{"RepairWorkflow" "SwitchingWorkflow" "PlannedOutageWorkflow"}
                              workflow-type))
      (throw (ex-info "Invalid Temporal outbox payload" {:code :invalid-workflow-command})))
    (try (let [client (or (:outbox-temporal-client config) (client service config))
               json (json/generate-string (assoc payload :schema_version 1))]
           (case (:subject row)
             "workflow.start"
             (let [options (-> (WorkflowOptions/newBuilder)
                               (.setWorkflowId workflow-id)
                               (.setTaskQueue (or (:temporal-task-queue config) "portal-processes"))
                               (.setWorkflowIdReusePolicy
                                WorkflowIdReusePolicy/WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                               (.setWorkflowIdConflictPolicy
                                WorkflowIdConflictPolicy/WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                               (.build))
                   stub (.newUntypedWorkflowStub client workflow-type options)]
               (try (.start stub (object-array [json]))
                    (catch WorkflowExecutionAlreadyStarted _ nil)))
             "workflow.signal" (let [stub (.newUntypedWorkflowStub client workflow-id)]
                                 (.signal stub "command" (object-array [json])))
             (throw (ex-info "Unknown Temporal destination command"
                             {:code :invalid-workflow-command}))))
         {:delivered true}
         (finally
           (when-not (:outbox-temporal-service config) (.shutdown service))))))
