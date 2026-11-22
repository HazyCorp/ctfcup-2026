(ns portal.shifts.service
  (:require [portal.ids :as ids]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.workorders.service :as workorders]))

(defn page [ds member query]
  (d/entity-page ds member "shifts" query nil
    {:columns "id,organization_id,district_id,outgoing_user_id,incoming_user_id,status,version,
               created_at,accepted_at,left(summary,240) AS summary,length(summary)>240 AS summary_truncated"}))

(defn get! [ds member id query]
  (let [shift (d/entity! ds member "shifts" id)
        limit (d/page-size query 50 100)
        cursor (get query "cursor")
        [_ kind position] (when (string? cursor) (re-matches #"(incidents|switching|workorders)\|([0-9]{1,10})" cursor))]
    (when (and cursor (nil? position)) (d/fail! 400 :invalid-cursor "Некорректный курсор снимка"))
    (merge shift
           (:page (db/execute-one! ds
                    ["SELECT shift_snapshot_page(?,?,?,?,?,?,?::integer) AS page"
                     (:id shift) (:organization-id member) (:district-id shift)
                     (when (workorders/crew-only? member) (:user-id member))
                     (or kind "") (if position (parse-long position) 0) limit])))))

(defn create!
  [ds member body]
  (org/require-role! member d/operations)
  (db/with-transaction [tx ds {:isolation :repeatable-read}]
    (let [district (org/require-district! tx member (:district-id body))
          summary (d/text! (:summary body) "summary" 10000)
          row (db/execute-one! tx
                ["INSERT INTO shifts(id,organization_id,district_id,outgoing_user_id,summary) VALUES (?,?,?,?,?) RETURNING *"
                 (ids/uuid7) (:organization-id member) district (:user-id member) summary])]
      (when-not (:fits (db/execute-one! tx
                         ["SELECT capture_shift_snapshot(?,?,?) AS fits"
                          (:id row) (:organization-id member) district]))
        (d/fail! 409 :snapshot-too-large "В снимке допускается до 1000 открытых документов и до 1 МиБ заголовков"))
      (d/audit-event! tx member district "shift" (:id row) "created" {})
      row)))

(defn accept!
  [ds member id body]
  (org/require-role! member #{"senior_dispatcher"})
  (db/with-transaction [tx ds]
    (let [row (db/execute-one! tx
                ["SELECT * FROM shifts WHERE id=?" (d/uuid id)])]
      (when-not row (d/fail! 404 :not-found "Объект не найден"))
      (d/require-version! row (:version body))
      (when (= (:user-id member) (:outgoing-user-id row))
        (d/fail! 403 :same-user "Смену должен принять другой диспетчер"))
      (when-not (= "pending" (:status row)) (d/fail! 409 :invalid-state "Смена уже принята"))
      (let
        [updated
         (db/execute-one!
          tx
          ["UPDATE shifts SET incoming_user_id=?,status='accepted',accepted_at=now(),version=version+1 WHERE id=? RETURNING *"
           (:user-id member) (:id row)])]
        (d/audit-event! tx member
                        (when (= (:organization-id member) (:organization-id row)) (:district-id row))
                        "shift" (:id row) "accepted" {})
        updated))))
