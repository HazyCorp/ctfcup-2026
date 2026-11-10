(ns portal.workorders.service
  (:require [next.jdbc :as jdbc] [portal.db :as db] [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.util UUID)))

(defn crew-only? [member]
  (and (contains? (:roles member) "crew_lead")
       (not-any? (:roles member) #{"dispatcher" "senior_dispatcher" "engineer" "org_admin"})))
(defn authorize-read! [member row]
  (when (and (crew-only? member) (not= (:user-id member) (:assignee-id row)))
    (d/fail! 404 :not-found "Наряд не найден")) row)
(defn with-assets [ds row]
  (assoc row :asset-ids (mapv :asset-id (db/execute! ds ["SELECT asset_id FROM workorder_assets WHERE workorder_id=? ORDER BY asset_id" (:id row)]))))
(defn list! [ds member]
  (mapv #(with-assets ds %) (d/list-entities ds member "workorders"
                            (when (crew-only? member) " AND assignee_id=?")
                            (when (crew-only? member) [(:user-id member)]))))
(defn get! [ds member id]
  (let [row (authorize-read! member (d/entity! ds member "workorders" id))]
    (assoc (with-assets ds row) :history (db/execute! ds ["SELECT * FROM workflow_history WHERE organization_id=? AND entity_type='workorder' AND entity_id=? ORDER BY created_at,id"
                                                        (:organization-id member) (:id row)]))))
(defn create! [ds member body]
  (org/require-role! member d/operations)
  (d/validate! [:map [:title [:string {:min 1 :max 200}]] [:asset-ids [:vector {:min 1 :max 100} :string]]
               [:description {:optional true} [:string {:max 10000}]] [:restrictions {:optional true} [:string {:max 5000}]]] body)
  (jdbc/with-transaction [tx ds]
    (let [district (org/require-district! tx member (:district-id body))
          assignee (d/require-person! tx member district (:assignee-id body) "crew_lead")
          incident (when (:incident-id body) (d/entity! tx member "incidents" (:incident-id body)))
          _ (when (and incident (not= district (:district-id incident))) (d/fail! 400 :district-mismatch "Авария относится к другому району"))
          id (UUID/randomUUID) workflow-id (str "repair/" (:organization-id member) "/" id)
          [start end] (d/schedule! body)
          asset-ids (d/reserve-assets! tx member district (:asset-ids body) "workorder" id start end)
          row (db/execute-one! tx ["INSERT INTO workorders(id,organization_id,district_id,incident_id,title,description,restrictions,author_id,assignee_id,scheduled_start,scheduled_end,workflow_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) RETURNING *"
                                   id (:organization-id member) district (:id incident) (:title body) (or (:description body) "") (or (:restrictions body) "")
                                   (:user-id member) assignee start end workflow-id])]
      (doseq [asset-id asset-ids]
        (db/execute! tx ["INSERT INTO workorder_assets(organization_id,workorder_id,asset_id) VALUES (?,?,?)" (:organization-id member) id asset-id]))
      (d/audit-event! tx member district "workorder" id "created" {:version 1 :status "pending"})
      (d/temporal! tx member district "workflow.start" {:workflow_type "RepairWorkflow" :workflow_id workflow-id
                                                        :organization_id (str (:organization-id member)) :entity_id (str id)})
      (assoc row :asset-ids asset-ids))))

(def transitions {"accept" [#{"assigned"} "accepted"] "report" [#{"accepted"} "reported"]
                  "close" [#{"reported"} "closed"] "cancel" [#{"assigned" "accepted" "reported"} "cancelled"]})
(defn action! [ds member id body]
  (let [id (d/uuid id) command-id (d/uuid (:command-id body)) hash (d/request-hash body)]
    (jdbc/with-transaction [tx ds]
      (let [row (authorize-read! member (d/entity! tx member "workorders" id true))]
        (if (d/existing-command! tx member "workorder" id command-id hash)
          (with-assets tx row)
          (let [action (:action body) [from _] (get transitions action)
                _ (when-not from (d/fail! 400 :invalid-action "Неизвестное действие"))
                _ (d/require-version! row (:version body))
                _ (when (or (:pending-command row) (not (contains? from (:status row))))
                    (d/fail! 409 :invalid-state "Действие недоступно на текущем этапе"))
                _ (if (contains? #{"accept" "report"} action)
                    (do (org/require-role! member #{"crew_lead"})
                        (when-not (= (:user-id member) (:assignee-id row)) (d/fail! 403 :not-assignee "Действие доступно назначенному руководителю бригады")))
                    (org/require-role! member d/operations))
                comment (if (= action "accept") (d/optional-text (:comment body) 10000) (d/text! (:comment body) "comment" 10000))
                file-id (when (= action "report") (d/uuid (:file-id body)))
                _ (when (and file-id (not (db/execute-one! tx ["SELECT id FROM files WHERE id=? AND organization_id=? AND owner_type='workorder' AND owner_id=? AND status='ready'"
                                                               file-id (:organization-id member) id])))
                    (d/fail! 400 :report-file-required "Прикрепите готовый файл отчёта к этому наряду"))
                payload {:workflow_type "RepairWorkflow" :workflow_id (:workflow-id row)
                         :organization_id (str (:organization-id member)) :entity_id (str id)
                         :command_id (str command-id) :action action :actor_id (str (:user-id member))
                         :comment comment :file_id (some-> file-id str)}]
            (db/execute! tx ["INSERT INTO workflow_commands(id,organization_id,entity_type,entity_id,action,actor_id,request_hash,payload) VALUES (?,?,'workorder',?,?,?,?,?)"
                             command-id (:organization-id member) id action (:user-id member) hash (db/jsonb payload)])
            (let [updated (db/execute-one! tx ["UPDATE workorders SET pending_command=?,version=version+1,updated_at=now() WHERE id=? RETURNING *" command-id id])]
              (d/audit-event! tx member (:district-id row) "workorder" id "command_requested" {:command_id (str command-id) :action action})
              (d/temporal! tx member (:district-id row) "workflow.signal" payload)
              (with-assets tx updated))))))))

(defn apply-workflow-projection!
  "Activity entry point. Uses the payload status when the persisted command is
   missing; a stable activity_id makes retries idempotent."
  [ds payload]
  (let [oid (d/uuid (or (:organization_id payload) (:organization-id payload)))
        id (d/uuid (or (:entity_id payload) (:entity-id payload)))
        activity-id (str (or (:activity_id payload) (:activity-id payload)))
        command-id (some-> (or (:command_id payload) (:command-id payload)) d/uuid)]
    (when (or (= activity-id "") (= activity-id "nil")) (throw (ex-info "Stable activity_id required" {})))
    (jdbc/with-transaction [tx ds]
      (let [row (db/execute-one! tx ["SELECT * FROM workorders WHERE id=? AND organization_id=? FOR UPDATE" id oid])]
        (when-not row (throw (ex-info "Workflow workorder not found" {:entity-id id})))
        (if (db/execute-one! tx ["SELECT id FROM workflow_history WHERE activity_id=?" activity-id])
          (with-assets tx row)
          (let [command (when command-id (db/execute-one! tx ["SELECT * FROM workflow_commands WHERE id=? AND organization_id=? AND entity_type='workorder' AND entity_id=?" command-id oid id]))
                action (:action command)
                target (if command-id (second (get transitions action)) "assigned")
                valid (if command-id
                        (and command (= "pending" (:status command)) (= command-id (:pending-command row))
                             (contains? (first (get transitions action)) (:status row)))
                        (= "pending" (:status row)))
                _ (when-not valid (throw (ex-info "Invalid workflow projection transition" {:status (:status row) :action action})))
                command-data (:payload command)
                actor-id (or (:actor-id command) (:author-id row))
                member {:organization-id oid :user-id actor-id}
                updated (db/execute-one! tx ["UPDATE workorders SET status=?,pending_command=NULL,version=version+1,updated_at=now(),report_file_id=COALESCE(?,report_file_id),report_comment=COALESCE(?,report_comment),closure_comment=COALESCE(?,closure_comment) WHERE id=? RETURNING *"
                                             target (when (= action "report") (d/uuid (:file_id command-data)))
                                             (when (= action "report") (:comment command-data))
                                             (when (contains? #{"close" "cancel"} action) (:comment command-data)) id])]
            (when command-id (db/execute! tx ["UPDATE workflow_commands SET status='applied',applied_at=now() WHERE id=?" command-id]))
            (db/execute! tx ["INSERT INTO workflow_history(id,organization_id,entity_type,entity_id,activity_id,from_status,to_status,command_id) VALUES (?,?,'workorder',?,?,?,?,?)"
                             (UUID/randomUUID) oid id activity-id (:status row) target command-id])
            (when (contains? #{"closed" "cancelled"} target) (d/release-assets! tx "workorder" id))
            (when (and (= "closed" target) (:incident-id row))
              (db/execute! tx ["UPDATE incidents SET status='resolved',version=version+1,updated_at=now() WHERE id=? AND organization_id=?" (:incident-id row) oid])
              (d/audit-event! tx member (:district-id row) "incident" (:incident-id row) "resolved" {:workorder_id (str id)}))
            (d/audit-event! tx member (:district-id row) "workorder" id target {:version (:version updated) :command_id (some-> command-id str)})
            (with-assets tx updated)))))))

(defn remind! [ds payload]
  (let [oid (d/uuid (:organization_id payload)) id (d/uuid (:entity_id payload))
        activity-id (str (:activity_id payload))]
    (when (or (= "" activity-id) (= "nil" activity-id)) (throw (ex-info "Stable activity_id required" {})))
    (jdbc/with-transaction [tx ds]
      (let [row (db/execute-one! tx ["SELECT * FROM workorders WHERE organization_id=? AND id=? FOR UPDATE" oid id])]
        (when-not row (throw (ex-info "Workorder missing" {})))
        (when (and (not (contains? #{"closed" "cancelled"} (:status row)))
                   (not (db/execute-one! tx ["SELECT id FROM workflow_history WHERE activity_id=?" activity-id])))
          (db/execute! tx ["INSERT INTO workflow_history(id,organization_id,entity_type,entity_id,activity_id,from_status,to_status) VALUES (?,?,'workorder',?,?,?,?)"
                           (UUID/randomUUID) oid id activity-id (:status row) (:status row)])
          (d/audit-event! tx {:organization-id oid :user-id (:author-id row)} (:district-id row) "workorder" id
                          (if (.isBefore (:scheduled-end row) (java.time.Instant/now)) "overdue" "reminder")
                          {:reminder_count (:reminder_count payload)}))
        row))))
