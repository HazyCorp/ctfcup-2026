(ns portal.auth
  (:require [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.organizations.service :as organizations]
            [portal.auth.security :as security]
            [portal.auth.sessions :as sessions]
            [portal.auth.passwords :as passwords]
            [portal.auth.recovery :as recovery])
  (:import [java.util UUID]
           [org.springframework.security.core.context SecurityContextHolder]
           [org.springframework.security.authentication UsernamePasswordAuthenticationToken]
           [org.springframework.security.core.authority SimpleGrantedAuthority]
           [org.springframework.security.core.userdetails User]
           [org.springframework.security.web.context HttpSessionSecurityContextRepository]
           [org.springframework.security.web.csrf CsrfToken]))

(def encoder passwords/encoder)

(defn hash-password [password] (.encode encoder password))

(defn ensure-test-client! [ds config] (security/ensure-test-client! ds config))

(defn failure
  [status code message]
  (throw (ex-info message {:status status :code code :message message})))

(defn valid-password!
  [password]
  (when-not (and (string? password)
                 (<= 12 (count password) 72)
                 (<= (alength (.getBytes ^String password "UTF-8")) 72))
    (failure 400
             :invalid_password
             "Пароль должен содержать от 12 до 72 символов, не более 72 байт UTF-8.")))

(defn public-user [row] (select-keys row [:id :email :display-name :must-change-password]))

(defn user-by-id
  [ds id]
  (db/execute-one! ds ["SELECT * FROM users WHERE id = ? AND enabled = true" id]))

(defn identity-from-context
  [ds]
  (let [authentication (.getAuthentication (SecurityContextHolder/getContext))]
    (when (and authentication
               (.isAuthenticated authentication)
               (not= "anonymousUser" (.getName authentication)))
      (try (public-user (user-by-id ds (UUID/fromString (.getName authentication))))
           (catch IllegalArgumentException _ nil)))))

(defn require-user!
  [request]
  (or (when (get-in request [:identity :id]) (:identity request))
      (failure 401 :unauthorized "Войдите в систему.")))

(defn establish-session!
  [request user]
  (let [servlet-request (:servlet-request request)
        servlet-response (:servlet-response request)
        old (.getSession servlet-request false)
        continuation (security/pending-authorization old)
        _ (when old (.invalidate old))
        principal (User. (str (:id user)) "" [(SimpleGrantedAuthority. "ROLE_USER")])
        authentication
        (UsernamePasswordAuthenticationToken. principal nil (.getAuthorities principal))
        context (SecurityContextHolder/createEmptyContext)]
    (.setAttribute (.getSession servlet-request true)
                   sessions/credential-version-attribute (:credential-version user))
    (.setAuthentication context authentication)
    (SecurityContextHolder/setContext context)
    (.saveContext (HttpSessionSecurityContextRepository.)
                  context
                  servlet-request
                  servlet-response)
    (when continuation
      (if (:must-change-password user)
        (do (.setAttribute (.getSession servlet-request) security/continuation-attribute continuation)
            nil)
        continuation))))

(defn me
  [ds request]
  (let [user (require-user! request)]
    {:user user :organizations (organizations/memberships-for-user ds (:id user))}))

(defn csrf
  [request]
  (let [^CsrfToken token (.getAttribute (:servlet-request request) (.getName CsrfToken))]
    {:token (.getToken token)}))

(defn register!
  [ds request]
  (let [{:keys [email password name organization_name]} (:body-params request)]
    (valid-password! password)
    (when-not (and (string? email)
                   (re-matches #"[^\s@]+@[^\s@]+\.[^\s@]+" email)
                   (string? name)
                   (<= 1 (count name) 150)
                   (string? organization_name)
                   (<= 1 (count organization_name) 200))
      (failure 400 :invalid_input "Проверьте email, имя и название организации."))
    (let [result (organizations/register! ds
                                          {:email (str/lower-case (str/trim email))
                                           :password-hash (hash-password password)
                                           :name name
                                           :organization-name organization_name})]
      (let [user (:user result)
            continuation (establish-session! request user)]
        (cond-> (me ds (assoc request :identity (public-user user)))
          continuation (assoc :redirect-url continuation))))))

(defn- reserve-login-attempt!
  [ds email client-addr]
  (jdbc/with-transaction [tx ds]
    ;; Charge in-flight checks before hashing. Release the per-account lock before the KDF.
    (db/execute! tx ["SELECT pg_advisory_xact_lock(hashtextextended(?, 806201))" email])
    (let [counts (db/execute-one!
                  tx
                  ["SELECT count(*) AS total, count(*) FILTER (WHERE client_addr=?::inet) AS source
                    FROM login_attempts WHERE email=? AND NOT success
                    AND attempted_at > now() - interval '15 minutes'" client-addr email])]
      (when (or (>= (:source counts) 2000) (>= (:total counts) 20000))
        (failure 429 :login_rate_limited "Слишком много попыток. Повторите через 15 минут."))
      (:id (db/execute-one! tx ["INSERT INTO login_attempts(email,client_addr,success)
                                 VALUES (?,?::inet,false) RETURNING id" email client-addr])))))

(defn login!
  [ds _config request]
  (let [{:keys [email password]} (:body-params request)
        normalized (when (string? email) (str/lower-case (str/trim email)))]
    (when-not (and (seq normalized) (<= (count normalized) 254) (string? password)
                   (<= (count password) 72) (<= (alength (.getBytes ^String password "UTF-8")) 72))
      (failure 401 :invalid_credentials "Неверный email или пароль."))
    (let [attempt (reserve-login-attempt! ds normalized (:remote-addr request))
          user (db/execute-one! ds ["SELECT * FROM users WHERE email=? AND enabled" normalized])
          stored (:password-hash user)]
      (when-not (and stored (.matches encoder password stored))
        (failure 401 :invalid_credentials "Неверный email или пароль."))
      (when (passwords/needs-upgrade? stored)
        ;; A password change or another successful login may already have replaced this hash.
        (db/execute! ds ["UPDATE users SET password_hash=? WHERE id=? AND password_hash=?"
                         (hash-password password) (:id user) stored]))
      (db/execute! ds ["UPDATE login_attempts SET success=true WHERE id=?" attempt])
      (let [continuation (establish-session! request user)]
        (cond-> (me ds (assoc request :identity (public-user user)))
          continuation (assoc :redirect-url continuation))))))

(defn logout!
  [request]
  (when-let [session (.getSession (:servlet-request request) false)] (.invalidate session))
  (SecurityContextHolder/clearContext)
  {:ok true})

(defn audit-user!
  [tx actor-id target-id action details organization-ids]
  (when (empty? organization-ids)
    (db/execute! tx ["INSERT INTO account_security_events(id,user_id,action) VALUES (?,?,?)"
                     (UUID/randomUUID) target-id action]))
  (doseq [oid organization-ids]
    (let [event-id (UUID/randomUUID)]
      (db/execute!
       tx
       ["INSERT INTO audit(id,organization_id,actor_id,entity_type,entity_id,action,details)
         VALUES (?,?,?,'user',?,?,?)"
        event-id oid actor-id target-id action (db/jsonb details)])
      (db/execute!
       tx
       ["INSERT INTO outbox(id,organization_id,destination,subject,payload) VALUES (?,?,'nats',?,?)"
        event-id oid (str "events." oid ".all.user." action)
        (db/jsonb {:event_id (str event-id)
                   :organization_id (str oid)
                   :entity_id (str target-id)
                   :type (str "user." action)})]))))

(defn change-password!
  [ds request]
  (let [user (require-user! request)
        row (user-by-id ds (:id user))
        {:keys [current_password new_password]} (:body-params request)]
    (valid-password! new_password)
    (when-not (and (string? current_password)
                   (.matches encoder current_password (:password-hash row)))
      (failure 403 :invalid_password "Текущий пароль неверен."))
    (let [new-hash (hash-password new_password)
          current-user
          (jdbc/with-transaction [tx ds]
            (let [locked (db/execute-one! tx
                                          ["SELECT password_hash FROM users WHERE id=? FOR UPDATE"
                                           (:id user)])]
              (when-not (= (:password-hash row) (:password-hash locked))
                (failure 409 :password_changed "Пароль уже изменён. Повторите вход."))
              (let [updated (db/execute-one! tx
                              ["UPDATE users SET password_hash=?, must_change_password=false, updated_at=now(),
                                credential_version=credential_version+1 WHERE id=? RETURNING id,credential_version"
                               new-hash (:id user)])]
                (recovery/invalidate-credentials! tx (:id user))
                (audit-user! tx (:id user) (:id user) "password_changed"
                             {:method "current_password" :actor_kind "authenticated_user"}
                             (map :id (organizations/memberships-for-user tx (:id user))))
                updated)))]
      (let [continuation (establish-session! request current-user)]
        (cond-> {:ok true} continuation (assoc :redirect-url continuation))))))

(defn sessions
  [ds request]
  (let [user (require-user! request)]
    {:items
     (db/execute!
      ds
      ["SELECT primary_id AS id, creation_time, last_access_time, expiry_time FROM spring_session WHERE principal_name = ? AND expiry_time > (extract(epoch FROM now())*1000)::bigint ORDER BY last_access_time DESC"
       (str (:id user))])}))

(defn revoke-session!
  [ds request]
  (let [user (require-user! request)]
    (db/execute! ds
                 ["DELETE FROM spring_session WHERE primary_id = ? AND principal_name = ?"
                  (get-in request [:path-params :id]) (str (:id user))])
    {:ok true}))

(defn routes
  [ds config]
  [["/api/auth/csrf" {:get #(hash-map :status 200 :body (csrf %))}]
   ["/api/auth/register" {:post #(hash-map :status 201 :body (register! ds %))}]
   ["/api/auth/login" {:post #(hash-map :status 200 :body (login! ds config %))}]
   ["/api/auth/logout" {:post #(hash-map :status 200 :body (logout! %))}]
   ["/api/auth/password" {:post #(hash-map :status 200 :body (change-password! ds %))}]
   ["/api/me" {:get #(hash-map :status 200 :body (me ds %))}]
   ["/api/sessions" {:get #(hash-map :status 200 :body (sessions ds %))}]
   ["/api/sessions/:id" {:delete #(hash-map :status 200 :body (revoke-session! ds %))}]])
