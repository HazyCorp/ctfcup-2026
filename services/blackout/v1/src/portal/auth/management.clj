(ns portal.auth.management
  (:require [clojure.string :as str]
            [clojure.java.io :as io]
            [next.jdbc :as jdbc]
            [portal.auth :as auth]
            [portal.auth.security :as security]
            [portal.auth.recovery :as recovery]
            [portal.db :as db]
            [portal.auth.keys :as keys]
            [portal.organizations.service :as organizations])
  (:import
    [java.util UUID]
    [java.net URI]
    [java.time Duration]
    [com.nimbusds.jose.jwk JWKSet RSAKey]
    [com.nimbusds.jose.jwk.source ImmutableJWKSet]
    [org.springframework.jdbc.datasource SingleConnectionDataSource]
    [org.springframework.security.oauth2.server.authorization.client RegisteredClient]
    [org.springframework.security.oauth2.server.authorization.settings ClientSettings TokenSettings]
    [org.springframework.security.oauth2.server.authorization OAuth2TokenType]
    [org.springframework.security.oauth2.server.authorization.config.annotation.web.configuration
     OAuth2AuthorizationServerConfiguration]
    [org.springframework.security.oauth2.core AuthorizationGrantType ClientAuthenticationMethod]
    [org.springframework.security.oauth2.jwt JwtValidators]))

(def allowed-scopes #{"openid" "profile" "assets:read" "telemetry:write"})

(defn admin!
  [ds request]
  (let [user (auth/require-user! request)
        member (organizations/require-membership! ds
                                                  (:id user)
                                                  (get-in request [:headers "x-organization-id"]))]
    (organizations/require-role! member #{"org_admin"})
    (when-not (:all-districts member)
      (auth/failure
       403
       :forbidden
       "Для управления общими учётными данными требуется доступ ко всем районам организации."))
    member))

(defn audit-client!
  [tx member id action]
  (let [event-id (UUID/randomUUID)
        oid (:organization-id member)]
    (db/execute!
     tx
     ["INSERT INTO audit(id,organization_id,actor_id,entity_type,entity_id,action) VALUES (?,?,?,'oidc_client',?,?)"
      event-id oid (:user-id member) id action])
    (db/execute!
     tx
     ["INSERT INTO outbox(id,organization_id,destination,subject,payload) VALUES (?,?,'nats',?,?)"
      event-id oid (str "events." oid ".all.oidc_client." action)
      (db/jsonb {:event_id (str event-id)
                 :organization_id (str oid)
                 :entity_id (str id)
                 :type (str "oidc_client." action)})])))

(defn client-view
  [row]
  {:id (:id row)
   :client-id (:client-id row)
   :name (:client-name row)
   :type (:client-type row)
   :redirect-uris (vec (remove str/blank? (str/split (or (:redirect-uris row) "") #",")))
   :scopes (vec (str/split (or (:scopes row) "") #","))
   :created-at (:created-at row)})

(defn clients
  [ds request]
  (let [member (admin! ds request)]
    {:items
     (mapv
      client-view
      (db/execute!
       ds
       ["SELECT p.*,c.client_id,c.client_name,c.redirect_uris,c.scopes FROM portal_oidc_clients p JOIN oauth2_registered_client c ON c.id=p.registered_client_id WHERE p.organization_id=? AND p.enabled ORDER BY p.created_at"
        (:organization-id member)]))}))

(defn valid-redirect?
  [value]
  (try (let [uri (URI. value)]
         (and (.isAbsolute uri)
              (some? (.getHost uri))
              (or (= -1 (.getPort uri)) (<= 1 (.getPort uri) 65535))
              (nil? (.getFragment uri))
              (nil? (.getUserInfo uri))
              (not (str/includes? value ","))
              (or (= "https" (.getScheme uri))
                  (and (= "http" (.getScheme uri))
                       (contains? #{"localhost" "127.0.0.1" "[::1]"} (.getHost uri))))))
       (catch Exception _ false)))

(defn- lock-client-admin! [tx member request]
  (db/execute-one! tx ["SELECT id FROM organizations WHERE id=? FOR NO KEY UPDATE"
                       (:organization-id member)])
  (admin! tx request))

(defn create-client!
  [ds request]
  (let [member (admin! ds request)
        {:keys [name type redirect_uris scopes]} (:body-params request)
        scopes (set scopes)]
    (when-not (and (string? name)
                   (<= 1 (count name) 150)
                   (contains? #{"public" "machine"} type)
                   (seq scopes)
                   (every? allowed-scopes scopes)
                   (if (= type "public")
                     (and (contains? scopes "openid")
                          (every? #{"openid" "profile"} scopes)
                          (vector? redirect_uris)
                          (<= 1 (count redirect_uris) 10)
                          (every? valid-redirect? redirect_uris)
                          (<= (count (str/join "," redirect_uris)) 1000))
                     (and (empty? redirect_uris)
                          (every? #{"assets:read" "telemetry:write"} scopes))))
      (auth/failure
       400
       :invalid_client
       "Проверьте тип клиента, scopes и точные redirect URI (HTTPS или HTTP localhost)."))
    (let [id (UUID/randomUUID)
          secret (when (= type "machine") (recovery/random-code))
          client-id (str "portal-" id)
          builder (-> (RegisteredClient/withId (str id))
                      (.clientId client-id)
                      (.clientName name)
                      (.clientAuthenticationMethod (if secret
                                                     ClientAuthenticationMethod/CLIENT_SECRET_BASIC
                                                     ClientAuthenticationMethod/NONE))
                      (.authorizationGrantType (if secret
                                                 AuthorizationGrantType/CLIENT_CREDENTIALS
                                                 AuthorizationGrantType/AUTHORIZATION_CODE))
                      (.clientSettings (-> (ClientSettings/builder)
                                           (.requireProofKey (nil? secret))
                                           (.setting "portal.organization_id"
                                                     (str (:organization-id member)))
                                           (.requireAuthorizationConsent false)
                                           (.build)))
                      (.tokenSettings (-> (TokenSettings/builder)
                                          (.accessTokenTimeToLive (Duration/ofMinutes 10))
                                          (.authorizationCodeTimeToLive (Duration/ofMinutes 2))
                                          (.reuseRefreshTokens false)
                                          (.build))))]
      (when secret (.clientSecret builder (auth/hash-password secret)))
      (doseq [scope scopes] (.scope builder scope))
      (doseq [uri redirect_uris] (.redirectUri builder uri))
      (jdbc/with-transaction [tx ds]
        (lock-client-admin! tx member request)
        (let [repo (security/client-repository (SingleConnectionDataSource. tx true))]
          (.save repo (.build builder))
          (db/execute!
           tx
           ["INSERT INTO portal_oidc_clients(id,organization_id,registered_client_id,client_type,created_by) VALUES (?,?,?,?,?)"
            id (:organization-id member) (str id) type (:user-id member)])
          (audit-client! tx member id "created")))
      (cond-> {:id id
               :client-id client-id
               :name name
               :type type
               :redirect-uris (or redirect_uris [])
               :scopes (vec scopes)}
        secret (assoc :client-secret secret)))))

(defn delete-client!
  [ds request]
  (let [member (admin! ds request)
        id (organizations/uuid (get-in request [:path-params :id]))]
    (jdbc/with-transaction [tx ds]
      (lock-client-admin! tx member request)
      (let
        [row
         (db/execute-one!
          tx
          ["SELECT * FROM portal_oidc_clients WHERE id=? AND organization_id=? AND enabled FOR UPDATE"
           id (:organization-id member)])]
        (when-not row (auth/failure 404 :not_found "Клиент не найден."))
        (db/execute! tx
                     ["DELETE FROM oauth2_authorization WHERE registered_client_id=?"
                      (:registered-client-id row)])
        (db/execute! tx
                     ["DELETE FROM oauth2_authorization_consent WHERE registered_client_id=?"
                      (:registered-client-id row)])
        (db/execute! tx ["UPDATE portal_oidc_clients SET enabled=false WHERE id=?" id])
        ;; Soft-disable the client so the audit trail survives; we clear the redirect URIs but
        ;; leave grant types in place.
        (db/execute!
         tx
         ["UPDATE oauth2_registered_client SET authorization_grant_types='revoked',client_authentication_methods='revoked' WHERE id=?"
          (:registered-client-id row)])
        (audit-client! tx member id "revoked")))
    {:ok true}))

(defn create-reset!
  [ds request]
  (let [member (admin! ds request)
        target (organizations/uuid (get-in request [:path-params :id]))
        code (recovery/random-code)]
    (jdbc/with-transaction [tx ds]
      (db/execute-one! tx ["SELECT id FROM users WHERE id=? FOR UPDATE" target])
      (let [memberships (db/execute!
                         tx
                         ["SELECT organization_id AS id FROM memberships WHERE user_id=?" target])]
        (when-not (some #(= (:id %) (:organization-id member)) memberships)
          (auth/failure 404 :not_found "Сотрудник не найден."))
        (when-not (= 1 (count memberships))
          (auth/failure 409
                        :shared_account
                        "Для общей учётной записи требуется самостоятельная смена пароля."))
        (db/execute!
         tx
         ["UPDATE password_reset_codes SET used_at=now() WHERE user_id=? AND used_at IS NULL"
          target])
        (db/execute!
         tx
         ["INSERT INTO password_reset_codes(id,organization_id,user_id,code_hash,expires_at,issued_by) VALUES (?,?,?,?,now()+interval '15 minutes',?)"
          (UUID/randomUUID) (:organization-id member) target (recovery/digest code) (:user-id member)])
        (auth/audit-user! tx (:user-id member) target "reset_requested")))
    {:code code :expires-in 900}))

(defn create-owner-code! [ds request]
  (let [user-id (:id (auth/require-user! request))
        password (get-in request [:body-params :current_password])]
    (jdbc/with-transaction [tx ds]
      (let [user (db/execute-one! tx
                   ["SELECT password_hash FROM users WHERE id=? AND enabled AND NOT must_change_password FOR UPDATE"
                    user-id])]
        (when-not (and user (string? password) (<= (alength (.getBytes ^String password "UTF-8")) 72)
                       (.matches auth/encoder password (:password-hash user)))
          (auth/failure 403 :invalid_password "Текущий пароль неверен."))
        {:code (recovery/replace-owner-code! tx user-id)}))))

(defn- admin-reset! [tx user-id code-hash]
  (let [reset (db/execute-one! tx
                ["SELECT organization_id,issued_by FROM password_reset_codes
                  WHERE user_id=? AND code_hash=? AND used_at IS NULL AND expires_at>now()
                    AND issued_by IS NOT NULL FOR UPDATE" user-id code-hash])]
    (when-not reset (auth/failure 400 :invalid_code "Код недействителен или истёк."))
    (let [memberships (db/execute! tx ["SELECT organization_id FROM memberships WHERE user_id=?" user-id])]
      (when-not (and (= 1 (count memberships))
                     (= (:organization-id reset) (:organization-id (first memberships))))
        (auth/failure 409 :shared_account "Членства изменились; код восстановления недействителен.")))
    (let [issuer (organizations/require-role!
                   (organizations/require-membership! tx (:issued-by reset) (:organization-id reset))
                   #{"org_admin"})]
      (when-not (:all-districts issuer)
        (auth/failure 403 :forbidden "Права выдавшего код администратора изменились.")))))

(defn reset-password!
  [ds request]
  (let [{:keys [code new_password]} (:body-params request)]
    (auth/valid-password! new_password)
    (when-not (and (string? code) (<= 32 (count code) 100))
      (auth/failure 400 :invalid_code "Код недействителен или истёк."))
    (let [owner? (recovery/owner-code? code)
          code-hash (recovery/digest code)
          candidate (db/execute-one!
                     ds [(if owner?
                           "SELECT user_id FROM owner_recovery_codes WHERE code_hash=?"
                           "SELECT user_id FROM password_reset_codes WHERE code_hash=? AND used_at IS NULL AND expires_at>now()")
                         code-hash])
          user-id (:user-id candidate)]
      (when-not user-id (auth/failure 400 :invalid_code "Код недействителен или истёк."))
      (let [password-hash (auth/hash-password new_password)]
        (jdbc/with-transaction [tx ds]
          (when-not (db/execute-one! tx ["SELECT id FROM users WHERE id=? AND enabled FOR UPDATE" user-id])
            (auth/failure 400 :invalid_code "Код недействителен или истёк."))
          (if owner?
            (when-not (db/execute-one! tx ["SELECT user_id FROM owner_recovery_codes WHERE user_id=? AND code_hash=?"
                                           user-id code-hash])
              (auth/failure 400 :invalid_code "Код недействителен или истёк."))
            (admin-reset! tx user-id code-hash))
          (db/execute! tx ["UPDATE users SET password_hash=?,must_change_password=false,updated_at=now(),
                            credential_version=credential_version+1 WHERE id=?" password-hash user-id])
          (recovery/invalidate-credentials! tx user-id)
          (auth/audit-user! tx user-id user-id "password_reset"))))
    {:ok true}))

(defn decoder
  [config]
  (let [decoder (OAuth2AuthorizationServerConfiguration/jwtDecoder (keys/source config false))]
    (.setJwtValidator decoder (JwtValidators/createDefaultWithIssuer (:public-base-url config)))
    decoder))

(defn machine!
  [ds decoder request scope]
  (let [header (get-in request [:headers "authorization"])
        token (when (and header (str/starts-with? header "Bearer ")) (subs header 7))]
    (when-not token (auth/failure 401 :unauthorized "Требуется access token."))
    (let
      [jwt (try (.decode decoder token)
                (catch Exception _
                  (auth/failure 401 :invalid_token "Недействительный access token.")))
       granted (set (.getClaimAsStringList jwt "scope"))
       authorization (.findByToken (:authorizations (security/repositories ds))
                                   token
                                   OAuth2TokenType/ACCESS_TOKEN)
       client
       (when authorization
         (db/execute-one!
          ds
          ["SELECT p.*,c.scopes FROM portal_oidc_clients p JOIN oauth2_registered_client c ON c.id=p.registered_client_id WHERE p.registered_client_id=? AND p.enabled AND p.client_type='machine'"
           (.getRegisteredClientId authorization)]))]
      (when-not (and (= "access" (.getClaimAsString jwt "token_use"))
                     (some #{"portal-api"} (.getAudience jwt))
                     authorization
                     (.isActive (.getAccessToken authorization))
                     client
                     (= (str (:organization-id client)) (.getClaimAsString jwt "organization_id")))
        (auth/failure 401 :invalid_token "Недействительный access token."))
      (when-not (and (contains? granted scope)
                     (contains? (set (str/split (:scopes client) #",")) scope))
        (auth/failure 403 :insufficient_scope "Недостаточный scope."))
      (when-let [requested (get-in request [:headers "x-organization-id"])]
        (when-not (= requested (str (:organization-id client)))
          (auth/failure 403 :forbidden "Нет доступа к организации.")))
      {:organization-id (:organization-id client) :client-id (:id client)})))

(defn integration-assets
  [ds decoder request]
  (let [machine (machine! ds decoder request "assets:read")]
    {:items
     (db/execute!
      ds
      ["SELECT id,district_id,designation,type,version FROM assets WHERE organization_id=? ORDER BY designation LIMIT 1000"
       (:organization-id machine)])}))

(defn routes
  [ds config]
  (let [decoder (decoder config)]
    [["/api/oidc/clients"
      {:get #(hash-map :status 200 :body (clients ds %))
       :post #(hash-map :status 201 :body (create-client! ds %))}]
     ["/api/oidc/clients/:id" {:delete #(hash-map :status 200 :body (delete-client! ds %))}]
     ["/api/members/:id/reset" {:post #(hash-map :status 201 :body (create-reset! ds %))}]
     ["/api/auth/recovery-code"
      {:post #(hash-map :status 201 :headers {"Cache-Control" "no-store"} :body (create-owner-code! ds %))}]
     ["/api/auth/reset" {:post #(hash-map :status 200 :body (reset-password! ds %))}]
     ["/api/integration/assets"
      {:get #(hash-map :status 200 :body (integration-assets ds decoder %))}]]))
