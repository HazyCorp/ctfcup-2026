(ns portal.workorders.process
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d])
  (:import (java.util UUID)
           (java.time Instant)))

(defn enqueue!
  [tx member row table entity-type workflow-type body validate-action!]
  (let [request-id (d/uuid (:command-id body))
        hash (d/request-hash body)]
    (if (d/existing-command! tx member entity-type (:id row) request-id hash)
      row
      (do
        (d/require-version! row (:version body))
        (when (:pending-command row)
          (d/fail! 409 :command-pending "Предыдущая команда ещё выполняется"))
        (validate-action! row body)
        (let [cid (ids/uuid7)
              start? (= "start" (:action body))
              workflow-id (or (:workflow-id row)
                              (d/workflow-id entity-type member (:id row)))
              payload {:workflow_type workflow-type
                       :workflow_id workflow-id
                       :organization_id (str (:organization-id member))
                       :entity_id (str (:id row))
                       :command_id (str cid)
                       :action (:action body)
                       :actor_id (str (:user-id member))
                       :comment (:comment body)
                       :conditions_confirmed (:conditions-confirmed body)
                       :observed_state (:observed-state body)}]
          (db/domain-one!
           tx
           ["INSERT INTO workflow_commands(id,request_id,organization_id,entity_type,entity_id,action,actor_id,request_hash,payload) VALUES (?,?,?,?,?,?,?,?,?)"
            cid request-id (:organization-id member) entity-type (:id row) (:action body) (:user-id member)
            hash (db/jsonb payload)])
          (let
            [updated
             (db/execute-one!
              tx
              [(str
                "UPDATE "
                table
                " SET pending_command=?,workflow_id=?,status=?,version=version+1,updated_at=now() WHERE id=? RETURNING *")
               cid workflow-id (if start? "pending" (:status row)) (:id row)])]
            (d/audit-event! tx
                            member
                            (:district-id row)
                            entity-type
                            (:id row)
                            "command_requested"
                            {:command_id (str cid) :action (:action body)})
            (d/temporal! tx
                         member
                         (:district-id row)
                         (if start? "workflow.start" "workflow.signal")
                         payload)
            updated))))))

(defn project!
  [ds payload {:keys [table entity-type initial-status transition switching?]}]
  (let [oid (d/uuid (:organization_id payload))
        id (d/uuid (:entity_id payload))
        aid (str (:activity_id payload))]
    (when (or (= aid "") (= aid "nil")) (throw (ex-info "Stable activity_id required" {})))
    (db/with-transaction [tx ds]
      (let [row (db/execute-one! tx
                                 [(str "SELECT * FROM "
                                       table
                                       " WHERE organization_id=? AND id=? FOR UPDATE") oid id])]
        (when-not row (throw (ex-info "Workflow entity missing" {})))
        (if (db/execute-one! tx ["SELECT id FROM workflow_history WHERE activity_id=?" aid])
          row
          (let
            [cid (some-> (or (:command_id payload)
                             (when (and switching? (= "pending" (:status row)))
                               (:pending-command row)))
                         d/uuid)
             command
             (when cid
               (db/execute-one!
                tx
                ["SELECT * FROM workflow_commands WHERE id=? AND organization_id=? AND entity_type=? AND entity_id=?"
                 cid oid entity-type id]))
             _ (when (and cid
                          (not (and command
                                    (= "pending" (:status command))
                                    (= cid (:pending-command row)))))
                 (throw (ex-info "Invalid process command" {})))
             action (:action command)
             reason (when (contains? #{"start" "activate" "confirm_step"} action)
                      (d/execution-conflict tx row entity-type action))
             result (if cid
                      (if reason
                        {:status (if (and switching? (= "start" action)) "cancelled" (:status row))}
                        (transition row action))
                      (if (= "pending" (:status row))
                        {:status initial-status}
                        (throw (ex-info "Invalid initial process state" {}))))
             target (:status result)
             updated
             (db/execute-one!
              tx
              (if switching?
                [(str
                  "UPDATE "
                  table
                  " SET status=?,current_step=?,pending_command=NULL,version=version+1,updated_at=now() WHERE id=? RETURNING *")
                 target (or (:current-step result) (:current-step row)) id]
                [(str
                  "UPDATE "
                  table
                  " SET status=?,pending_command=NULL,version=version+1,updated_at=now() WHERE id=? RETURNING *")
                 target id]))
             member {:organization-id oid :user-id (or (:actor-id command) (:author-id row))}]
            (when cid
              (db/write!
               tx
               ["UPDATE workflow_commands SET status=?,applied_at=clock_timestamp() WHERE id=?"
                (if reason "rejected" "applied") cid]))
            (db/write!
             tx
             ["INSERT INTO workflow_history(id,organization_id,entity_type,entity_id,activity_id,from_status,to_status,command_id) VALUES (?,?,?,?,?,?,?,?)"
              (ids/uuid7) oid entity-type id aid (:status row) target cid])
            (when (contains? #{"completed" "cancelled"} target)
              (d/release-assets! tx entity-type id))
            (d/audit-event! tx
                            member
                            (:district-id row)
                            entity-type
                            id
                            (if reason "command_rejected" target)
                            (cond-> {:version (:version updated)
                                     :command_id (some-> cid str)
                                     :current_step (:current-step updated)}
                              reason (assoc :reason reason)))
            updated))))))

(defn remind!
  [ds payload table entity-type]
  (let [oid (d/uuid (:organization_id payload))
        id (d/uuid (:entity_id payload))
        aid (str (:activity_id payload))]
    (when (or (= aid "") (= aid "nil")) (throw (ex-info "Stable activity_id required" {})))
    (db/with-transaction [tx ds]
      (let [row (db/execute-one! tx
                                 [(str "SELECT * FROM "
                                       table
                                       " WHERE organization_id=? AND id=? FOR UPDATE") oid id])]
        (when-not row (throw (ex-info "Process missing" {})))
        (when (and (not (contains? #{"completed" "cancelled"} (:status row)))
                   (not (db/execute-one! tx
                                         ["SELECT id FROM workflow_history WHERE activity_id=?"
                                          aid])))
          (db/write!
           tx
           ["INSERT INTO workflow_history(id,organization_id,entity_type,entity_id,activity_id,from_status,to_status) VALUES (?,?,?,?,?,?,?)"
            (ids/uuid7) oid entity-type id aid (:status row) (:status row)])
          (d/audit-event! tx
                          {:organization-id oid}
                          (:district-id row)
                          entity-type
                          id
                          (if (.isBefore (:scheduled-end row) (Instant/now)) "overdue" "reminder")
                          {:reminder_count (:reminder_count payload)}))
        row))))
