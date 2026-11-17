(ns portal.organizations.members
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.util UUID)))

(defn districts
  [ds member]
  (let [[scope & params] (org/district-scope member "id")]
    (db/execute! ds
                 (into [(str "SELECT * FROM districts WHERE organization_id=? AND "
                             scope
                             " ORDER BY name") (:organization-id member)]
                       params))))

(defn create-district!
  [ds member body]
  (org/require-role! member #{"org_admin"})
  (when-not (:all-districts member)
    (d/fail! 403 :forbidden "Нельзя создавать районы за пределами своей области"))
  (db/with-transaction [tx ds]
    (let [row (db/execute-one!
               tx
               ["INSERT INTO districts(id,organization_id,name) VALUES (?,?,?) RETURNING *"
                (ids/uuid7) (:organization-id member) (d/text! (:name body) "name" 200)])]
      (d/audit-event! tx member (:id row) "district" (:id row) "created" {})
      row)))

(defn list!
  [ds member]
  (let
    [rows
     (db/execute!
      ds
      ["SELECT u.id,u.email,u.display_name,m.enabled,m.all_districts,
                               ARRAY(SELECT role FROM unnest(m.roles) role ORDER BY role) AS roles,
                               ARRAY(SELECT district_id FROM unnest(m.district_ids) district_id ORDER BY district_id) AS district_ids
                             FROM memberships m JOIN users u ON u.id=m.user_id WHERE m.organization_id=? ORDER BY u.display_name,u.id"
       (:organization-id member)])]
    (if (:all-districts member)
      rows
      (into []
            (keep (fn [row]
                    (let [visible (filterv (:district-ids member) (:district-ids row))]
                      (when (or (:all-districts row) (seq visible))
                        (assoc row :district-ids visible)))))
            rows))))

(defn- validate-grant!
  [tx member body]
  (d/validate! [:map [:roles [:vector {:min 1 :max 5} :string]] [:all-districts :boolean]
                [:district-ids {:optional true} [:vector {:max 500} :string]]
                [:enabled {:optional true} :boolean]]
               body)
  (when-not (every? org/roles (:roles body)) (d/fail! 400 :invalid-role "Неизвестная роль"))
  (when (and (:all-districts body) (not (:all-districts member)))
    (d/fail! 403 :forbidden "Нельзя расширить область доступа за пределы своей"))
  (doseq [id (:district-ids body)] (org/require-district! tx member id))
  (when (and (not (:all-districts body)) (empty? (:district-ids body)))
    (d/fail! 400 :district-required "Выберите хотя бы один район")))

(defn- write-grant!
  [tx member user-id body]
  (db/write! tx
               ["DELETE FROM membership_roles WHERE user_id=? AND organization_id=?" user-id
                (:organization-id member)])
  (doseq [role (set (:roles body))]
    (db/write! tx
                 ["INSERT INTO membership_roles(user_id,organization_id,role) VALUES (?,?,?)"
                  user-id (:organization-id member) role]))
  (db/write! tx
               ["DELETE FROM membership_districts WHERE user_id=? AND organization_id=?" user-id
                (:organization-id member)])
  (doseq [id (set (:district-ids body))]
    (db/write!
     tx
     ["INSERT INTO membership_districts(user_id,organization_id,district_id) VALUES (?,?,?)" user-id
      (:organization-id member) (d/uuid id)]))
  (db/write!
   tx
   ["UPDATE memberships SET all_districts=?,enabled=? WHERE user_id=? AND organization_id=?"
    (:all-districts body) (not (false? (:enabled body))) user-id (:organization-id member)]))

(defn- lock-grant-authority!
  [tx member]
  ;; Both grant paths lock the target user first, then serialize writes to the organization.
  (db/execute-one! tx ["SELECT id FROM organizations WHERE id=? FOR NO KEY UPDATE"
                       (:organization-id member)])
  (org/require-role! (org/require-membership! tx (:user-id member) (:organization-id member))
                     #{"org_admin"}))

(defn create!
  [ds member body]
  (org/require-role! member #{"org_admin"})
  (db/with-transaction [tx ds]
    (let
      [user
       (db/execute-one!
        tx
        ["SELECT id FROM users WHERE email=lower(trim(?)) AND enabled
            AND (email_verified OR email LIKE '%@example.test') FOR NO KEY UPDATE"
         (:email body)])
       member (lock-grant-authority! tx member)]
      (validate-grant! tx member body)
      (when-not user (d/fail! 404 :user-not-found "Пользователь должен сначала зарегистрироваться"))
      (db/write! tx
                   ["INSERT INTO memberships(user_id,organization_id,all_districts) VALUES (?,?,?)"
                    (:id user) (:organization-id member) (:all-districts body)])
      (write-grant! tx member (:id user) body)
      (d/audit-event! tx
                      member
                      nil
                      "membership" (:id user)
                      "created" {:roles (:roles body) :district_ids (:district-ids body)})
      (first (filter #(= (:id user) (:id %)) (list! tx member))))))

(defn update!
  [ds member id body]
  (org/require-role! member #{"org_admin"})
  (db/with-transaction [tx ds]
    (db/execute! tx ["SELECT id FROM users WHERE id=? FOR NO KEY UPDATE" (d/uuid id)])
    (let [member (lock-grant-authority! tx member)]
      (validate-grant! tx member body)
      (let [id (d/uuid id)
            target (db/execute-one!
                    tx
                    ["SELECT * FROM memberships WHERE user_id=? AND organization_id=? FOR UPDATE" id
                     (:organization-id member)])]
        (when-not target (d/fail! 404 :not-found "Сотрудник не найден"))
        (when-not (:all-districts member)
          (when (:all-districts target)
            (d/fail! 403 :forbidden "Нельзя менять сотрудника вне своей области"))
          (doseq
            [district
             (db/execute!
              tx
              ["SELECT district_id FROM membership_districts WHERE user_id=? AND organization_id=?"
               id (:organization-id member)])]
            (org/require-district! tx member (:district-id district))))
        (write-grant! tx member id body)
        ;; A scoped caller cannot modify a full administrator. An all-district caller
        ;; is itself proof the organization had a full administrator before this change.
        (when-not
          (db/execute-one!
           tx
           ["SELECT m.user_id FROM memberships m JOIN membership_roles r USING(user_id,organization_id)
             JOIN users u ON u.id=m.user_id WHERE m.organization_id=? AND m.enabled AND u.enabled
             AND r.role='org_admin' AND (m.all_districts OR NOT ?) LIMIT 1"
            (:organization-id member) (:all-districts member)])
          (d/fail! 409
                   :last-administrator
                   "В организации должен оставаться активный администратор"))
        (d/audit-event! tx
                        member
                        nil
                        "membership" id
                        "updated" {:roles (:roles body)
                                   :enabled (:enabled body)
                                   :district_ids (:district-ids body)})
        (first (filter #(= id (:id %)) (list! tx member)))))))
