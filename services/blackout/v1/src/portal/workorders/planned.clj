(ns portal.workorders.planned
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.workorders.process :as process])
  (:import (java.util UUID)
           (java.time Instant)))

(defn list! [ds member] (d/list-entities ds member "planned_outages"))

(defn create!
  [ds member body]
  (org/require-role! member d/operations)
  (d/validate! [:map [:title [:string {:min 1 :max 200}]]
                [:asset-ids [:vector {:min 1 :max 100} :string]] [:scheduled-start :string]
                [:scheduled-end :string]]
               body)
  (db/with-transaction [tx ds]
    (let
      [id (ids/uuid7)
       district (org/require-district! tx member (:district-id body))
       [start end] (d/schedule! body)
       wid (d/workflow-id "planned_outage" member id)
       ids (d/reserve-assets! tx member district (:asset-ids body) "planned_outage" id start end)
       row
       (db/execute-one!
        tx
        ["INSERT INTO planned_outages(id,organization_id,district_id,title,author_id,workflow_id,scheduled_start,scheduled_end,asset_ids) VALUES (?,?,?,?,?,?,?,?,?) RETURNING *"
         id (:organization-id member) district (:title body) (:user-id member) wid start end
         (db/jsonb (mapv str ids))])]
      (d/audit-event! tx member district "planned_outage" id "created" {})
      (d/temporal! tx
                   member
                   district
                   "workflow.start"
                   {:workflow_type "PlannedOutageWorkflow"
                    :workflow_id wid
                    :organization_id (str (:organization-id member))
                    :entity_id (str id)})
      row)))

(defn- equipment-occupied?
  [tx row include-pending?]
  (let [oid (:organization-id row)
        eid (:id row)]
    ;; All callers hold their own outage row. Serialize on the same equipment
    ;; rows, in the same UUID order as schedule creation, then read current state.
    (db/execute! tx
      ["SELECT a.id FROM assets a JOIN asset_reservations r ON r.asset_id=a.id
        WHERE r.organization_id=? AND r.entity_type='planned_outage' AND r.entity_id=?
        ORDER BY a.id FOR UPDATE OF a" oid eid])
    (db/execute-one! tx
      ["SELECT 1 FROM asset_reservations ours
        JOIN asset_reservations other ON other.organization_id=ours.organization_id
          AND other.asset_id=ours.asset_id AND other.entity_type=ours.entity_type AND other.active
        JOIN planned_outages p ON p.id=other.entity_id AND p.organization_id=other.organization_id
        LEFT JOIN workflow_commands c ON c.id=p.pending_command
        WHERE ours.organization_id=? AND ours.entity_type='planned_outage' AND ours.entity_id=?
          AND p.id<>ours.entity_id AND (p.status='active' OR (? AND c.status='pending' AND c.action='activate'))
        LIMIT 1" oid eid include-pending?])))

(defn- validate-action!
  [tx row body]
  (let [allowed {"activate" #{"scheduled"} "complete" #{"active"} "cancel" #{"scheduled" "active"}}]
    (when-not (contains? (get allowed (:action body) #{}) (:status row))
      (d/fail! 409 :invalid-state "Действие недоступно на текущем этапе"))
    (d/text! (:comment body) "comment" 5000)
    (when (= "activate" (:action body))
      (when (.isBefore (Instant/now) (:scheduled-start row))
        (d/fail! 409 :before-scheduled-start "Плановое отключение ещё не должно начаться"))
      (when (equipment-occupied? tx row true)
        (d/fail! 409 :equipment-conflict "Оборудование занято другим плановым отключением")))))

(defn action!
  [ds member id body]
  (org/require-role! member d/operations)
  (db/with-transaction [tx ds]
    (process/enqueue! tx
                      member
                      (d/entity! tx member "planned_outages" id true)
                      "planned_outages"
                      "planned_outage"
                      "PlannedOutageWorkflow"
                      body
                      (partial validate-action! tx))))

(defn- transition
  [row action]
  (let [from {"activate" #{"scheduled"} "complete" #{"active"} "cancel" #{"scheduled" "active"}}
        to {"activate" "active" "complete" "completed" "cancel" "cancelled"}]
    (when-not (contains? (get from action #{}) (:status row))
      (throw (ex-info "Invalid planned outage transition" {})))
    {:status (get to action)}))

(defn apply-workflow-projection!
  [ds payload]
  (process/project! ds
                    payload
                    {:table "planned_outages"
                     :entity-type "planned_outage"
                     :initial-status "scheduled"
                     :transition transition
                     :rejection-reason (fn [tx row command]
                                         (when (and (= "activate" (:action command))
                                                    (equipment-occupied? tx row false))
                                           "equipment_conflict"))}))

(defn remind! [ds payload] (process/remind! ds payload "planned_outages" "planned_outage"))
