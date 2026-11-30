(ns portal.incidents.service
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.util UUID)))

(defn validated
  [body]
  (d/validate! [:map [:title [:string {:min 1 :max 200}]]
                [:description {:optional true} [:string {:max 10000}]]
                [:priority [:enum "low" "normal" "high" "critical"]]
                [:affected-consumers {:optional true} [:int {:min 0 :max 10000000}]]]
               body))

(defn page [ds member query]
  (d/document-archive-page ds member query "incidents"
    (or (get query "columns")
        (when (= "options" (get query "view")) "t.id,t.district_id,t.title,t.created_at"))))

(defn get! [ds member id] (d/entity! ds member "incidents" id))

(defn create!
  [ds member body]
  (org/require-role! member d/operations)
  (validated body)
  (db/with-transaction [tx ds]
    (let
      [district (org/require-district! tx member (:district-id body))
       asset (d/entity! tx member "assets" (:asset-id body))
       _ (when-not (= district (:district-id asset))
           (d/fail! 400 :district-mismatch "Оборудование относится к другому району"))
       responsible (when (:responsible-id body)
                     (d/require-person! tx member district (:responsible-id body) nil))
       row
       (db/execute-one!
        tx
        ["INSERT INTO incidents(id,organization_id,district_id,asset_id,title,description,priority,author_id,responsible_id,affected_consumers,expected_restoration_at) VALUES (?,?,?,?,?,?,?,?,?,?,?) RETURNING *"
         (ids/uuid7) (:organization-id member) district (:id asset) (:title body)
         (or (:description body) "") (:priority body) (:user-id member) responsible
         (or (:affected-consumers body) 0) (d/timestamp (:expected-restoration-at body))])]
      (d/audit-event! tx member district "incident" (:id row) "created" {:version (:version row)})
      row)))

(defn update!
  [ds member id body]
  (org/require-role! member d/operations)
  (validated body)
  (when-not (contains? #{"open" "in_progress" "resolved"} (:status body))
    (d/fail! 400 :invalid-status "Некорректный статус аварии"))
  (db/with-transaction [tx ds]
    (let
      [old (d/entity! tx member "incidents" id true)
       _ (d/require-version! old (:version body))
       _ (when (and (contains? body :asset-id) (not= (:asset-id old) (d/uuid (:asset-id body))))
           (d/fail! 400 :asset-fixed "Оборудование зарегистрированной аварии изменить нельзя"))
       _ (when (and (contains? body :district-id) (not= (:district-id old) (d/uuid (:district-id body))))
           (d/fail! 400 :district-fixed "Район зарегистрированной аварии изменить нельзя"))
       responsible (when (:responsible-id body)
                     (d/require-person! tx member (:district-id old) (:responsible-id body) nil))
       row
       (db/execute-one!
        tx
        ["UPDATE incidents SET title=?,description=?,priority=?,status=?,responsible_id=?,affected_consumers=?,expected_restoration_at=?,version=version+1,updated_at=now() WHERE id=? RETURNING *"
         (:title body) (or (:description body) "") (:priority body) (:status body) responsible
         (or (:affected-consumers body) 0) (d/timestamp (:expected-restoration-at body))
         (:id old)])]
      (d/audit-event! tx
                      member
                      (:district-id row)
                      "incident" (:id row)
                      "updated" {:version (:version row) :status (:status row)})
      row)))
