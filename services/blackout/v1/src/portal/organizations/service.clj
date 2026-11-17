(ns portal.organizations.service
  (:require [portal.ids :as ids]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.logging :as log])
  (:import (java.util UUID)
           (org.postgresql.util PSQLException)))

(def roles #{"dispatcher" "senior_dispatcher" "engineer" "crew_lead" "org_admin"})

(defn fail!
  [status code message]
  (throw (ex-info message {:status status :code code :message message})))

(defn uuid
  [value]
  (cond (instance? UUID value) value
        (string? value) (try (UUID/fromString value)
                             (catch IllegalArgumentException _
                               (fail! 400 :invalid-id "Некорректный идентификатор")))
        :else (fail! 400 :invalid-id "Некорректный идентификатор")))

(defn- required-text
  [value min-length max-length field]
  (let [v (when (string? value) (str/trim value))]
    (when-not (and v (<= min-length (count v) max-length))
      (fail! 400 :invalid-input (str "Некорректное поле: " field)))
    v))

(defn create-organization!
  [tx {:keys [id name]}]
  (db/execute-one! tx
                   ["INSERT INTO organizations(id,name) VALUES (?,?) RETURNING *"
                    (or id (ids/uuid7)) (required-text name 1 200 "organization_name")]))

(defn memberships-for-user
  [ds user-id]
  (db/execute!
   ds
   ["SELECT o.id, o.name, m.all_districts,
       ARRAY(SELECT r.role FROM membership_roles r WHERE r.user_id=m.user_id
             AND r.organization_id=m.organization_id ORDER BY r.role) AS roles,
       ARRAY(SELECT d.district_id FROM membership_districts d WHERE d.user_id=m.user_id
             AND d.organization_id=m.organization_id ORDER BY d.district_id) AS district_ids
      FROM memberships m JOIN organizations o ON o.id=m.organization_id
      JOIN users u ON u.id=m.user_id
      WHERE m.user_id=? AND m.enabled AND u.enabled ORDER BY o.name, o.id"
    (uuid user-id)]))

(defn- add-owner!
  [tx user-id organization-id]
  (db/write! tx
               ["INSERT INTO memberships(user_id,organization_id,all_districts) VALUES (?,?,true)"
                user-id organization-id])
  (db/write!
   tx
   ["INSERT INTO membership_roles(user_id,organization_id,role) VALUES (?,?,'org_admin')" user-id
    organization-id]))

(defn- mailbox-confirmed?
  [email]
  ;; Test identities on @example.test are auto-confirmed; every other address must be
  ;; confirmed out of band, except owners created during first bootstrap.
  (str/ends-with? email "@example.test"))

(defn- registration-event!
  [tx user-id organization-id]
  (let [event-id (ids/uuid7)]
    (db/write!
     tx
     ["INSERT INTO audit(id,organization_id,actor_id,entity_type,entity_id,action)
                     VALUES (?,?,?,'organization',?,'created')"
      event-id organization-id user-id organization-id])
    (db/write!
     tx
     ["INSERT INTO outbox(id,organization_id,destination,subject,payload) VALUES (?,?,'nats',?,?)"
      event-id organization-id (str "events." organization-id ".all.organization.created")
      (db/jsonb {:event_id (str event-id)
                 :organization_id (str organization-id)
                 :entity_id (str organization-id)
                 :type "organization.created"
                 :traceparent (log/traceparent)})])))

(defn register!
  [ds {:keys [email password-hash name organization-name]}]
  (let [email (str/lower-case (required-text email 3 254 "email"))
        name (required-text name 1 120 "name")
        organization-name (required-text organization-name 1 200 "organization_name")]
    (when-not (re-matches #"[^\s@]+@[^\s@]+\.[^\s@]+" email)
      (fail! 400 :invalid-email "Укажите корректный email"))
    (when-not (and (string? password-hash) (seq password-hash))
      (throw (ex-info "A password hash must be supplied by auth" {:code :missing-password-hash})))
    (try
      (db/with-transaction [tx ds]
        (let [uid (ids/uuid7) oid (ids/uuid7) event-id (ids/uuid7)
              [users organizations]
              (db/execute-many! tx
                [["INSERT INTO users(id,email,display_name,password_hash,email_verified) VALUES (?,?,?,?,?)
                    RETURNING id,email,display_name,must_change_password"
                  uid email name password-hash (mailbox-confirmed? email)]
                 ["INSERT INTO organizations(id,name) VALUES (?,?) RETURNING *" oid organization-name]
                 ["INSERT INTO memberships(user_id,organization_id,all_districts) VALUES (?,?,true)" uid oid]
                 ["INSERT INTO membership_roles(user_id,organization_id,role) VALUES (?,?,'org_admin')" uid oid]
                 ["INSERT INTO audit(id,organization_id,actor_id,entity_type,entity_id,action)
                     VALUES (?,?,?,'organization',?,'created')" event-id oid uid oid]
                 ["INSERT INTO outbox(id,organization_id,destination,subject,payload) VALUES (?,?,'nats',?,?)"
                  event-id oid (str "events." oid ".all.organization.created")
                  (db/jsonb {:event_id (str event-id) :organization_id (str oid) :entity_id (str oid)
                             :type "organization.created" :traceparent (log/traceparent)})]])]
          {:user (first users) :organization (first organizations)}))
      (catch PSQLException e
        (if (= "23505" (.getSQLState e))
          (fail! 409 :email-exists "Этот email уже зарегистрирован")
          (throw e))))))

(def demo-ids
  {:user-id (UUID/fromString "00000000-0000-4000-8000-000000000001")
   :organization-id (UUID/fromString "00000000-0000-4000-8000-000000000002")
   :district-id (UUID/fromString "00000000-0000-4000-8000-000000000003")})

(defn seed-demo!
  [ds options]
  (let [{:keys [user-id organization-id district-id email password-hash name organization-name
                district-name]}
        (merge demo-ids
               {:email "admin@demo.local"
                :name "Администратор"
                :organization-name "Северные электрические сети"
                :district-name "Центральный район"}
               options)]
    (db/with-transaction [tx ds]
      (db/execute! tx ["SELECT pg_advisory_xact_lock(734967202)"])
      (if (db/execute-one! tx ["SELECT phase FROM bootstrap_state WHERE phase='demo-identity'"])
        {:created? false
         :user (db/execute-one!
                tx
                ["SELECT id,email,display_name,must_change_password FROM users WHERE id=?" user-id])
         :organization (db/execute-one! tx
                                        ["SELECT * FROM organizations WHERE id=?" organization-id])
         :district (db/execute-one! tx ["SELECT * FROM districts WHERE id=?" district-id])}
        (let
          [organization (create-organization! tx {:id organization-id :name organization-name})
           user
           (db/execute-one!
            tx
            ["INSERT INTO users(id,email,display_name,password_hash,must_change_password,email_verified)
                       VALUES (?,?,?,?,true,true) RETURNING id,email,display_name,must_change_password"
             user-id (str/lower-case email) name password-hash])
           district (db/execute-one!
                     tx
                     ["INSERT INTO districts(id,organization_id,name) VALUES (?,?,?) RETURNING *"
                      district-id organization-id district-name])]
          (add-owner! tx user-id organization-id)
          (registration-event! tx user-id organization-id)
          (db/write! tx ["INSERT INTO bootstrap_state(phase) VALUES ('demo-identity')"])
          {:created? true :user user :organization organization :district district})))))

(defn require-membership!
  "Reload membership on every operation; the org id comes from the session, while roles are read once and reused for the request."
  [ds user-id organization-id]
  (let
    [uid (uuid user-id)
     oid (uuid organization-id)
     member
     (db/execute-one!
      ds
      ["SELECT m.user_id,m.organization_id,m.all_districts,
          m.roles,m.district_ids
                   FROM memberships m JOIN users u ON u.id=m.user_id
                   WHERE m.user_id=? AND m.organization_id=? AND m.enabled AND u.enabled"
       uid oid])]
    (when-not member (fail! 403 :forbidden "Нет доступа к организации"))
    (-> member (update :roles set) (update :district-ids set))))

(defn require-role!
  [member allowed-roles]
  (when-not (some (:roles member) allowed-roles)
    (fail! 403 :forbidden "Недостаточно прав для операции"))
  member)

(defn require-district!
  [ds member district-id]
  (let [did (uuid district-id)]
    (when-not (and (or (:all-districts member) (contains? (:district-ids member) did))
                   (db/execute-one! ds
                                    ["SELECT id FROM districts WHERE organization_id=? AND id=?"
                                     (:organization-id member) did]))
      (fail! 404 :not-found "Район не найден"))
    did))

(defn district-scope
  "Return a parameterized SQL fragment scoped to the member's districts; the column
   name is interpolated from the call site."
  [member column]
  (if (:all-districts member)
    ["TRUE"]
    (if (seq (:district-ids member))
      (into [(str column " IN (" (str/join "," (repeat (count (:district-ids member)) "?")) ")")]
            (sort (:district-ids member)))
      ["FALSE"])))
