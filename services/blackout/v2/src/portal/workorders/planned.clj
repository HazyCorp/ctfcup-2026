(ns portal.workorders.planned
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.workorders.process :as process])
  (:import (java.util UUID)
           (java.time Instant)))

(defn page [ds member query] (d/entity-page ds member "planned_outages" query))

(defn get! [ds member id] (d/entity! ds member "planned_outages" id))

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

(defn- validate-action!
  [row body]
  (let [allowed {"activate" #{"scheduled"} "complete" #{"active"} "cancel" #{"scheduled" "active"}}]
    (when-not (contains? (get allowed (:action body) #{}) (:status row))
      (d/fail! 409 :invalid-state "Действие недоступно на текущем этапе"))
    (d/text! (:comment body) "comment" 5000)
    (when (and (= "activate" (:action body)) (.isBefore (Instant/now) (:scheduled-start row)))
      (d/fail! 409 :before-scheduled-start "Плановое отключение ещё не должно начаться"))))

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
                      validate-action!)))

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
                     :transition transition}))

(defn remind! [ds payload] (process/remind! ds payload "planned_outages" "planned_outage"))
