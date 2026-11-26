(ns portal.workorders.service
  (:require [portal.ids :as ids]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.util UUID)))

(defn crew-only?
  [member]
  (and (contains? (:roles member) "crew_lead")
       (not-any? (:roles member) #{"dispatcher" "senior_dispatcher" "engineer" "org_admin"})))

(defn authorize-read!
  [member row]
  (when (and (crew-only? member) (not= (:user-id member) (:assignee-id row)))
    (d/fail! 404 :not-found "Наряд не найден"))
  row)

(defn with-assets
  [ds row]
  (assoc row
         :asset-ids
         (mapv :asset-id
               (db/execute!
                ds
                ["SELECT asset_id FROM workorder_assets WHERE organization_id=? AND workorder_id=? ORDER BY asset_id"
                 (:organization-id row) (:id row)]))))

(defn page [ds member query]
  (let [assigned? (or (crew-only? member) (= "me" (get query "assigned")))]
    (d/document-archive-page ds member query "workorders"
      (str "t.*, ARRAY(SELECT a.asset_id FROM workorder_assets a "
           "WHERE a.workorder_id=t.id AND a.organization_id=t.organization_id ORDER BY a.asset_id) AS asset_ids")
      (when assigned? " AND t.assignee_id=?") (when assigned? [(:user-id member)]))))

(defn get! [ds member id & [query]]
  (let [row (authorize-read! member (d/entity! ds member "workorders" id))
        history (d/archive-page ds query 100
                  "SELECT * FROM workflow_history WHERE organization_id=? AND entity_type='workorder' AND entity_id=?"
                  [(:organization-id member) (:id row)] true)
        incident-description
        (when (:incident-id row)
          (:description (db/execute-one! ds
                          ["SELECT description FROM incidents WHERE id=?"
                           (:incident-id row)])))]
    ;; Return the latest page first, preserving the existing chronological array inside each page.
    (cond-> (assoc (with-assets ds row)
                   :history (vec (rseq (:items history)))
                   :incident-description incident-description)
      (:next-cursor history) (assoc :next-cursor (:next-cursor history)))))

(defn create!
  [ds member body]
  (org/require-role! member d/operations)
  (d/validate! [:map [:title [:string {:min 1 :max 200}]]
                [:asset-ids [:vector {:min 1 :max 100} :string]]
                [:description {:optional true} [:string {:max 10000}]]
                [:restrictions {:optional true} [:string {:max 5000}]]]
               body)
  (db/with-transaction [tx ds]
    (let
      [district (org/require-district! tx member (:district-id body))
       assignee (d/require-person! tx member district (:assignee-id body) "crew_lead")
       incident (when (:incident-id body) (d/entity! tx member "incidents" (:incident-id body) true))
       _ (when (and incident (not= district (:district-id incident)))
           (d/fail! 400 :district-mismatch "Авария относится к другому району"))
       id (ids/uuid7)
       workflow-id (d/workflow-id "repair" member id)
       [start end] (d/schedule! body)
       asset-ids (d/reserve-assets! tx member district (:asset-ids body) "workorder" id start end)
       row
       (db/execute-one!
        tx
        ["INSERT INTO workorders(id,organization_id,district_id,incident_id,title,description,restrictions,author_id,assignee_id,scheduled_start,scheduled_end,workflow_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) RETURNING *"
         id (:organization-id member) district (:id incident) (:title body)
         (or (:description body) "") (or (:restrictions body) "") (:user-id member) assignee start
         end workflow-id])]
      (db/write! tx
        (into [(str "INSERT INTO workorder_assets(organization_id,workorder_id,asset_id) VALUES "
                    (str/join "," (repeat (count asset-ids) "(?,?,?)")))]
              (mapcat (fn [asset-id] [(:organization-id member) id asset-id]) asset-ids)))
      (d/audit-event! tx member district "workorder" id "created" {:version 1 :status "pending"})
      (d/temporal! tx
                   member
                   district
                   "workflow.start"
                   {:workflow_type "RepairWorkflow"
                    :workflow_id workflow-id
                    :organization_id (str (:organization-id member))
                    :entity_id (str id)})
      (assoc row :asset-ids asset-ids))))

(def transitions
  {"accept" [#{"assigned"} "accepted"]
   "report" [#{"accepted"} "reported"]
   "close" [#{"reported"} "closed"]
   "cancel" [#{"assigned" "accepted" "reported"} "cancelled"]})

(defn action!
  [ds member id body]
  (let [id (d/uuid id)
        request-id (d/uuid (:command-id body))
        hash (d/request-hash body)
        version (:version body)
        version (when (and (integer? version) (<= Integer/MIN_VALUE version Integer/MAX_VALUE))
                  (int version))
        ;; Preserve Java UUID parsing rather than widen accepted formats to the
        ;; PostgreSQL uuid input grammar. SQL checks errors in the original order.
        body (if (= "report" (:action body))
               (assoc body :file-id (try (str (d/uuid (:file-id body)))
                                        (catch clojure.lang.ExceptionInfo _ nil)))
               body)]
    (db/with-transaction [tx ds]
      (let [previous (d/scoped-command tx member request-id)
            command-id (or (:id previous) (ids/uuid7))
            row (db/domain-one! tx
                  ["SELECT * FROM portal_submit_workorder(?,?,?,?,?,?,?,?,?,?)"
                   (:user-id member) (:organization-id member) id command-id version
                   (db/jsonb body) hash (ids/uuid7) (ids/uuid7) (log/traceparent)])]
        (when-not previous
          (db/write! tx ["UPDATE workflow_commands SET request_id=? WHERE id=?" request-id command-id]))
        (with-assets tx row)))))

(defn apply-workflow-projection!
  "Activity entry point. Uses the payload status when the persisted command is
   missing; a stable activity_id makes retries idempotent."
  [ds payload]
  (let [oid (d/uuid (or (:organization_id payload) (:organization-id payload)))
        id (d/uuid (or (:entity_id payload) (:entity-id payload)))
        activity-id (str (or (:activity_id payload) (:activity-id payload)))
        command-id (some-> (or (:command_id payload) (:command-id payload))
                           d/uuid)]
    (when (or (= activity-id "") (= activity-id "nil"))
      (throw (ex-info "Stable activity_id required" {})))
    (db/with-transaction [tx ds]
      (let [row (db/execute-one!
                 tx
                 ["SELECT * FROM workorders WHERE id=? AND organization_id=? FOR UPDATE" id oid])]
        (when-not row (throw (ex-info "Workflow workorder not found" {:entity-id id})))
        (if (db/execute-one! tx ["SELECT id FROM workflow_history WHERE activity_id=?" activity-id])
          (with-assets tx row)
          (let
            [command
             (when command-id
               (db/execute-one!
                tx
                ["SELECT * FROM workflow_commands WHERE id=? AND organization_id=? AND entity_type='workorder' AND entity_id=?"
                 command-id oid id]))
             action (:action command)
             valid (if command-id
                     (and command
                          (= "pending" (:status command))
                          (= command-id (:pending-command row))
                          (contains? (first (get transitions action)) (:status row)))
                     (= "pending" (:status row)))
             _ (when-not valid
                 (throw (ex-info "Invalid workflow projection transition"
                                 {:status (:status row) :action action})))
             reason (when (= "accept" action) (d/execution-conflict tx row "workorder" action))
             target (cond reason (:status row) command-id (second (get transitions action)) :else "assigned")
             _ (when (and (contains? #{"closed" "cancelled"} target) (:incident-id row))
                 (db/execute-one! tx
                   ["SELECT id FROM incidents WHERE id=? AND organization_id=? FOR UPDATE" (:incident-id row) oid]))
             command-data (:payload command)
             actor-id (or (:actor-id command) (:author-id row))
             member {:organization-id oid :user-id actor-id}
             updated
             (db/execute-one!
              tx
              ["UPDATE workorders SET status=?,pending_command=NULL,version=version+1,updated_at=now(),incident_id=COALESCE(?,incident_id),report_file_id=COALESCE(?,report_file_id),report_comment=COALESCE(?,report_comment),closure_comment=COALESCE(?,closure_comment) WHERE id=? RETURNING *"
               (some-> (:incident_id command-data) d/uuid)
               target (when (= action "report") (d/uuid (:file_id command-data)))
               (when (= action "report") (:comment command-data))
               (when (contains? #{"close" "cancel"} action) (:comment command-data)) id])]
            (when command-id
              (db/write!
               tx
               ["UPDATE workflow_commands SET status=?,applied_at=clock_timestamp() WHERE id=?"
                (if reason "rejected" "applied") command-id]))
            (db/write!
             tx
             ["INSERT INTO workflow_history(id,organization_id,entity_type,entity_id,activity_id,from_status,to_status,command_id) VALUES (?,?,'workorder',?,?,?,?,?)"
              (ids/uuid7) oid id activity-id (:status row) target command-id])
            (when (contains? #{"closed" "cancelled"} target) (d/release-assets! tx "workorder" id))
            (when (and (= "closed" target) (:incident-id row)
                       (db/execute-one! tx
                         ["UPDATE incidents i SET status='resolved',version=version+1,updated_at=now()
                           WHERE id=? AND organization_id=? AND status<>'resolved'
                             AND NOT EXISTS (SELECT 1 FROM workorders w WHERE w.organization_id=i.organization_id
                               AND w.incident_id=i.id AND w.status NOT IN ('closed','cancelled'))
                           RETURNING id" (:incident-id row) oid]))
              (d/audit-event! tx
                              member
                              (:district-id row)
                              "incident" (:incident-id row)
                              "resolved" {:workorder_id (str id)}))
            (d/audit-event! tx
                            member
                            (:district-id row)
                            "workorder"
                            id
                            (if reason "command_rejected" target)
                            (cond-> {:version (:version updated) :command_id (some-> command-id str)}
                              reason (assoc :reason reason)))
            (with-assets tx updated)))))))

(defn remind!
  [ds payload]
  (let [oid (d/uuid (:organization_id payload))
        id (d/uuid (:entity_id payload))
        activity-id (str (:activity_id payload))]
    (when (or (= "" activity-id) (= "nil" activity-id))
      (throw (ex-info "Stable activity_id required" {})))
    (db/with-transaction [tx ds]
      (let [row (db/execute-one!
                 tx
                 ["SELECT * FROM workorders WHERE organization_id=? AND id=? FOR UPDATE" oid id])]
        (when-not row (throw (ex-info "Workorder missing" {})))
        (when (and (not (contains? #{"closed" "cancelled"} (:status row)))
                   (not (db/execute-one! tx
                                         ["SELECT id FROM workflow_history WHERE activity_id=?"
                                          activity-id])))
          (db/write!
           tx
           ["INSERT INTO workflow_history(id,organization_id,entity_type,entity_id,activity_id,from_status,to_status) VALUES (?,?,'workorder',?,?,?,?)"
            (ids/uuid7) oid id activity-id (:status row) (:status row)])
          (d/audit-event!
           tx
           {:organization-id oid}
           (:district-id row)
           "workorder"
           id
           (if (.isBefore (:scheduled-end row) (java.time.Instant/now)) "overdue" "reminder")
           {:reminder_count (:reminder_count payload)}))
        row))))
