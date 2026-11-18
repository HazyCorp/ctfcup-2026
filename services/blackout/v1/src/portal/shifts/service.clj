(ns portal.shifts.service
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.workorders.service :as workorders])
  (:import (java.util UUID)))

(defn- redact-snapshot
  [visible row]
  (if-let [workorders (get (:snapshot row) :workorders)]
    (assoc-in row [:snapshot :workorders]
              (filterv #(= (:district-id row) (get visible (d/uuid (:id %)))) workorders))
    row))

(defn- visible-shifts
  [rows ds member]
  (if (workorders/crew-only? member)
    (let [ids (into #{} (comp (mapcat #(get-in % [:snapshot :workorders])) (map :id)) rows)
          assignments (when (seq ids)
                        (db/execute! ds
                          ["SELECT id,district_id FROM workorders WHERE organization_id=? AND assignee_id=?
                            AND id IN (SELECT value::uuid FROM jsonb_array_elements_text(?::jsonb))"
                           (:organization-id member) (:user-id member) (db/jsonb (vec ids))]))
          visible (into {} (map (juxt :id :district-id)) assignments)]
      (mapv #(redact-snapshot visible %) rows))
    rows))

(defn page [ds member query]
  (update (d/entity-page ds member "shifts" query) :items visible-shifts ds member))

(defn get! [ds member id]
  (first (visible-shifts [(d/entity! ds member "shifts" id)] ds member)))

(defn create!
  [ds member body]
  (org/require-role! member d/operations)
  (db/with-transaction [tx ds
                          {:isolation :repeatable-read}]
    (let
      [district (org/require-district! tx member (:district-id body))
       summary (d/text! (:summary body) "summary" 10000)
       collections [["incidents" "incidents" "'resolved'"]
                    ["workorders" "workorders" "'closed','cancelled'"]
                    ["switching" "switching_programs" "'completed','cancelled'"]]
       snapshots (db/execute-many! tx
                   (mapv (fn [[_ table terminal]]
                           [(str "SELECT id,title,status,version FROM " table
                                 " WHERE organization_id=? AND district_id=? AND status NOT IN ("
                                 terminal ") ORDER BY created_at")
                            (:organization-id member) district])
                         collections))
       snapshot (into {} (map (fn [[kind] rows] [kind (mapv #(update % :id str) rows)])
                              collections snapshots))
       row
       (db/execute-one!
        tx
        ["INSERT INTO shifts(id,organization_id,district_id,outgoing_user_id,summary,snapshot) VALUES (?,?,?,?,?,?) RETURNING *"
         (ids/uuid7) (:organization-id member) district (:user-id member) summary
         (db/jsonb snapshot)])]
      (d/audit-event! tx member district "shift" (:id row) "created" {})
      row)))

(defn accept!
  [ds member id body]
  (org/require-role! member #{"senior_dispatcher"})
  (db/with-transaction [tx ds]
    (let [row (d/entity! tx member "shifts" id true)]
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
        (d/audit-event! tx member (:district-id row) "shift" (:id row) "accepted" {})
        updated))))
