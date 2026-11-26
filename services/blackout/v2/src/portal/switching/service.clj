(ns portal.switching.service
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.workorders.process :as process])
  (:import (java.util UUID)))

(defn page [ds member query]
  (d/document-archive-page ds member query "switching_programs"))

(defn get! [ds member id] (d/entity! ds member "switching_programs" id))

(defn- validate!
  [tx member district body]
  (d/validate! [:map [:title [:string {:min 1 :max 200}]]
                [:steps
                 [:vector {:min 1 :max 100}
                  [:map [:asset-id :string] [:action [:enum "open" "close"]]
                   [:condition [:string {:min 1 :max 2000}]]]]]]
               body)
  (doseq [asset (d/entities! tx member "assets" (map :asset-id (:steps body)))]
      (when-not (and (= district (:district-id asset)) (= "switch" (:type asset)))
        (d/fail! 400
                 :invalid-equipment
                 "Переключения доступны для коммутационных аппаратов выбранного района"))))

(defn create!
  [ds member body]
  (org/require-role! member d/operations)
  (db/with-transaction [tx ds]
    (let
      [district (org/require-district! tx member (:district-id body))
       _ (validate! tx member district body)
       [start end] (d/schedule! body)
       row
       (db/execute-one!
        tx
        ["INSERT INTO switching_programs(id,organization_id,district_id,title,author_id,steps,scheduled_start,scheduled_end) VALUES (?,?,?,?,?,?,?,?) RETURNING *"
         (ids/uuid7) (:organization-id member) district (:title body) (:user-id member)
         (db/jsonb (:steps body)) start end])]
      (d/audit-event! tx member district "switching" (:id row) "created" {:version 1})
      row)))

(defn update!
  [ds member id body]
  (org/require-role! member d/operations)
  (db/with-transaction [tx ds]
    (let [row (d/entity! tx member "switching_programs" id true)]
      (d/require-version! row (:version body))
      (when-not (contains? #{"draft" "approved"} (:status row))
        (d/fail! 409 :invalid-state "Запущенную программу нельзя изменять"))
      (validate! tx member (:district-id row) body)
      (let
        [[start end] (d/schedule! body)
         updated
         (db/execute-one!
          tx
          ["UPDATE switching_programs SET title=?,steps=?,scheduled_start=?,scheduled_end=?,author_id=?,status='draft',approved_version=NULL,approved_by=NULL,approved_at=NULL,version=version+1,updated_at=now() WHERE id=? RETURNING *"
           (:title body) (db/jsonb (:steps body)) start end (:user-id member) (:id row)])]
        (d/audit-event! tx
                        member
                        (:district-id row)
                        "switching" (:id row)
                        "updated" {:version (:version updated) :approval_invalidated true})
        updated))))

(defn approve!
  [ds member id body]
  (org/require-role! member #{"senior_dispatcher"})
  (db/with-transaction [tx ds]
    (let [row (db/execute-one! tx
                               ["SELECT * FROM switching_programs WHERE id=?"
                                (d/uuid id)])]
      (when-not row (d/fail! 404 :not-found "Объект не найден"))
      (d/require-version! row (:version body))
      (when (= (:author-id row) (:user-id member))
        (d/fail! 403 :same-author "Автор не может согласовать свою программу"))
      (when-not (= "draft" (:status row))
        (d/fail! 409 :invalid-state "Согласование доступно для черновика"))
      (let
        [updated
         (db/execute-one!
          tx
          ["UPDATE switching_programs SET status='approved',approved_version=version,approved_by=?,approved_at=now(),updated_at=now() WHERE id=? RETURNING *"
           (:user-id member) (:id row)])]
        (d/audit-event! tx
                        member
                        (when (= (:organization-id row) (:organization-id member))
                          (:district-id row))
                        "switching" (:id row)
                        "approved" {:version (:version row)})
        updated))))

(defn- validate-action!
  [row body]
  (case (:action body)
    "start" (when-not (and (= "approved" (:status row)) (= (:approved-version row) (:version row)))
              (d/fail! 409 :approval-required "Требуется согласование текущей версии"))
    "confirm_step" (do (when-not (= "running" (:status row))
                         (d/fail! 409 :invalid-state "Программа не выполняется"))
                       (d/text! (:comment body) "comment" 5000)
                       (let [step (nth (:steps row) (:current-step row) nil)]
                         (when-not (and step
                                        (true? (:conditions-confirmed body))
                                        (= (:action step) (:observed-state body)))
                           (d/fail!
                            400
                            :confirmation-required
                            "Подтвердите условия и наблюдаемое положение аппарата текущего шага"))))
    "cancel" (do (when-not (= "running" (:status row))
                   (d/fail! 409 :invalid-state "Отмена недоступна на текущем этапе"))
                 (d/text! (:comment body) "comment" 5000))
    (d/fail! 400 :invalid-action "Неизвестное действие")))

(defn action!
  [ds member id body]
  (org/require-role! member d/operations)
  (db/with-transaction [tx ds]
    (let [row (d/entity! tx member "switching_programs" id true)
          existing (d/existing-command! tx
                                        member
                                        "switching"
                                        (:id row)
                                        (d/uuid (:command-id body))
                                        (d/request-hash body))]
      (when (and (= "start" (:action body)) (not existing))
        (d/require-version! row (:version body))
        (validate-action! row body)
        (validate! tx member (:district-id row) row)
        (d/reserve-assets! tx
                           member
                           (:district-id row)
                           (map :asset-id (:steps row))
                           "switching"
                           (:id row)
                           (d/timestamp (:scheduled-start row))
                           (d/timestamp (:scheduled-end row))))
      (process/enqueue! tx
                        member
                        row
                        "switching_programs"
                        "switching"
                        "SwitchingWorkflow"
                        body
                        validate-action!))))

(defn- transition
  [row action]
  (case action
    "start"
    (if (= "pending" (:status row)) {:status "running"} (throw (ex-info "Invalid start" {})))
    "confirm_step" (if (= "running" (:status row))
                     (let [step (inc (:current-step row))]
                       {:status (if (= step (:step-count row)) "completed" "running")
                        :current-step step})
                     (throw (ex-info "Invalid step" {})))
    "cancel"
    (if (= "running" (:status row)) {:status "cancelled"} (throw (ex-info "Invalid cancel" {})))
    (throw (ex-info "Unknown command" {}))))

(defn apply-workflow-projection!
  [ds payload]
  (process/project! ds
                    payload
                    {:table "portal_switching_projection"
                     :entity-type "switching"
                     :initial-status "running"
                     :transition transition
                     :switching? true}))

(defn remind! [ds payload] (process/remind! ds payload "portal_switching_projection" "switching"))
