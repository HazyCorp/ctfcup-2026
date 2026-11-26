(ns portal.auth.security
  (:require [portal.auth.passwords :as passwords]
            [portal.auth.sessions :as sessions]
            [portal.auth.fast-session :as fast-session]
            [clojure.java.io :as io]
            [portal.auth.keys :as keys]
            [portal.db :as db]
            [portal.organizations.service :as organizations]
            [clojure.string :as str])
  (:import
    [com.fasterxml.jackson.databind ObjectMapper MapperFeature]
    [com.fasterxml.jackson.databind.module SimpleModule]
    [com.fasterxml.jackson.datatype.jsr310.ser InstantSerializer]
    [com.fasterxml.jackson.datatype.jsr310.deser InstantDeserializer]
    [java.time Instant]
    [java.net URLEncoder]
    [java.nio.charset StandardCharsets]
    [org.springframework.security.jackson2 SecurityJackson2Modules]
    [org.springframework.security.oauth2.server.authorization.jackson2
     OAuth2AuthorizationServerJackson2Module]
    [org.springframework.security.oauth2.server.authorization.client
     JdbcRegisteredClientRepository$RegisteredClientRowMapper
     JdbcRegisteredClientRepository$RegisteredClientParametersMapper]
    [org.springframework.security.oauth2.server.authorization
     JdbcOAuth2AuthorizationService$OAuth2AuthorizationRowMapper
     JdbcOAuth2AuthorizationService$OAuth2AuthorizationParametersMapper]
    [com.nimbusds.jose.jwk JWKSet RSAKey]
    [com.nimbusds.jose.jwk.source ImmutableJWKSet]
    [java.time Duration]
    [java.util HashMap ArrayList]
    [org.springframework.context.support GenericApplicationContext]
    [org.springframework.context ApplicationContext]
    [org.springframework.jdbc.core JdbcTemplate]
    [org.springframework.jdbc.datasource DataSourceTransactionManager]
    [org.springframework.transaction.support TransactionTemplate TransactionCallback]
    [org.springframework.security.config Customizer ObjectPostProcessor]
    [org.springframework.security.config.annotation.authentication.builders
     AuthenticationManagerBuilder]
    [org.springframework.security.config.annotation.web.builders HttpSecurity]
    [org.springframework.security.oauth2.server.authorization.authentication
     OAuth2AuthorizationCodeRequestAuthenticationProvider OAuth2AuthorizationCodeRequestAuthenticationValidator
     OAuth2AuthorizationCodeRequestAuthenticationException OAuth2AuthorizationCodeRequestAuthenticationToken]
    [org.springframework.security.oauth2.server.authorization.config.annotation.web.configurers
     OAuth2AuthorizationServerConfigurer]
    [org.springframework.security.oauth2.server.authorization.config.annotation.web.configuration
     OAuth2AuthorizationServerConfiguration]
    [org.springframework.security.oauth2.server.authorization OAuth2Authorization OAuth2AuthorizationCode
     JdbcOAuth2AuthorizationService
     JdbcOAuth2AuthorizationConsentService]
    [org.springframework.security.oauth2.server.authorization.client JdbcRegisteredClientRepository
     RegisteredClient]
    [org.springframework.security.oauth2.server.authorization.settings AuthorizationServerSettings
     ClientSettings TokenSettings]
    [org.springframework.security.oauth2.server.authorization.token JwtGenerator
     OAuth2AccessTokenGenerator OAuth2RefreshTokenGenerator DelegatingOAuth2TokenGenerator
     OAuth2TokenGenerator OAuth2TokenCustomizer]
    [org.springframework.security.oauth2.jwt NimbusJwtEncoder]
    [org.springframework.security.oauth2.core AuthorizationGrantType ClientAuthenticationMethod]
    [org.springframework.security.web FilterChainProxy]
    [org.springframework.security.web AuthenticationEntryPoint]
    [org.springframework.security.web.savedrequest DefaultSavedRequest HttpSessionRequestCache]
    [org.springframework.security.web.context HttpSessionSecurityContextRepository
     SecurityContextHolderFilter]
    [org.springframework.security.core.context SecurityContextHolder]
    [org.springframework.web.filter OncePerRequestFilter]
    [org.springframework.security.oauth2.core OAuth2AuthenticationException OAuth2Error]
    [org.springframework.security.web.csrf HttpSessionCsrfTokenRepository
     CsrfTokenRequestAttributeHandler]
    [org.springframework.security.web.util.matcher RequestMatcher]
    [org.springframework.session.jdbc JdbcIndexedSessionRepository]
    [org.springframework.session.web.http SessionRepositoryFilter CookieHttpSessionIdResolver
     DefaultCookieSerializer]))

(defn customize
  [f]
  (reify
   Customizer
     (customize [_ x] (f x))))

(defn register! [context name bean] (.registerSingleton (.getBeanFactory context) name bean) bean)

(defn tolerate-clock-correction!
  [claims]
  ;; SAS checks the persisted nbf with zero clock skew (unlike its JWT decoder).
  ;; A small backward NTP/VM correction must not reject a just-issued token.
  ;; Keep issued-at, expiration and revocation unchanged.
  (.notBefore claims (.minusSeconds (.getIssuedAt (.build claims)) 1)))

(defn persistence-mapper
  []
  (doto (ObjectMapper.)
    (.registerModules
     (into []
           (remove #(= "com.fasterxml.jackson.datatype.jsr310.JavaTimeModule" (.getName (class %))))
           (SecurityJackson2Modules/getModules (.getContextClassLoader (Thread/currentThread)))))
    (.registerModule (doto (SimpleModule. "portal-java-time")
                       (.addSerializer Instant InstantSerializer/INSTANCE)
                       (.addDeserializer Instant InstantDeserializer/INSTANT)))
    (.registerModule (OAuth2AuthorizationServerJackson2Module.))
    ;; Jackson can't see java.time fields on JDK 21; we add the SAS mixin for Duration
    ;; but handle Instant ourselves in a helper.
    (.configure MapperFeature/INFER_PROPERTY_MUTATORS false)))

(defonce ^:private shared-mapper (delay (persistence-mapper)))

(defn client-repository
  "A transaction-scoped client writer does not initialize authorization metadata."
  [ds]
  (doto (JdbcRegisteredClientRepository. (JdbcTemplate. ds))
    (.setRegisteredClientRowMapper
     (doto (JdbcRegisteredClientRepository$RegisteredClientRowMapper.)
       (.setObjectMapper @shared-mapper)))
    (.setRegisteredClientParametersMapper
     (doto (JdbcRegisteredClientRepository$RegisteredClientParametersMapper.)
       (.setObjectMapper @shared-mapper)))))

(def ^:dynamic *authorizing-session* nil)

(defn- check-grant-write!
  [^JdbcTemplate jdbc ^JdbcOAuth2AuthorizationService store ^OAuth2Authorization grant]
  (let [client-id (.getRegisteredClientId grant)
        user-grant? (and (= AuthorizationGrantType/AUTHORIZATION_CODE (.getAuthorizationGrantType grant))
                         (some? (.getAttribute grant "java.security.Principal")))
        principal (.getPrincipalName grant)
        uid (when user-grant? (java.util.UUID/fromString principal))
        exists? (fn [sql & args] (seq (.queryForList jdbc sql (object-array args))))
        reject! #(throw (OAuth2AuthenticationException. "invalid_grant"))]
    ;; Password changes lock users before removing grants. Holding the same row
    ;; through save makes an exchange either finish before revocation or see it.
    (when (and user-grant? (not (exists? "SELECT id FROM users WHERE id=? AND enabled
                                          AND NOT must_change_password FOR SHARE" uid)))
      (reject!))
    ;; Client removal locks its management row before deleting authorizations.
    (when (and (not= client-id "portal-test")
               (not (exists? "SELECT id FROM portal_oidc_clients WHERE registered_client_id=?
                              AND enabled FOR SHARE" client-id)))
      (reject!))
    (when user-grant?
      (when (and (not= client-id "portal-test")
                 (not (exists? "SELECT 1 FROM memberships m JOIN portal_oidc_clients p USING (organization_id)
                                WHERE p.registered_client_id=? AND m.user_id=? AND m.enabled" client-id uid)))
        (reject!))
      (if *authorizing-session*
        (when-not (and (= principal (:principal *authorizing-session*))
                       (exists? "SELECT s.session_id FROM spring_session s JOIN users u ON u.id=?
                                 WHERE s.session_id=? AND s.principal_name=? AND u.credential_version=?
                                 AND s.expiry_time>(extract(epoch FROM clock_timestamp())*1000)::bigint
                                 FOR SHARE OF s"
                                uid (:id *authorizing-session*) principal (:version *authorizing-session*)))
          (reject!))
        (do
          ;; A previously loaded code must still exist; JDBC.save would insert
          ;; it again if revocation deleted the row after the provider's read.
          (when-not (exists? "SELECT id FROM oauth2_authorization WHERE id=? FOR UPDATE" (.getId grant))
            (reject!))
          (when (some-> (.getAccessToken grant) .isActive)
            (let [current (.findById store (.getId grant))]
              (when-not (some-> current (.getToken OAuth2AuthorizationCode) .isActive)
                (reject!)))))))))

(defn- build-repositories
  [ds]
  (let [jdbc (JdbcTemplate. ds)
        clients (client-repository ds)
        transaction (TransactionTemplate. (DataSourceTransactionManager. ds))
        authorizations
        (doto (JdbcOAuth2AuthorizationService. jdbc clients)
          (.setAuthorizationRowMapper
           (doto (JdbcOAuth2AuthorizationService$OAuth2AuthorizationRowMapper. clients)
             (.setObjectMapper @shared-mapper)))
          (.setAuthorizationParametersMapper
           (doto (JdbcOAuth2AuthorizationService$OAuth2AuthorizationParametersMapper.)
             (.setObjectMapper @shared-mapper))))]
    {:clients clients
     ;; The mapper loads the registered client while holding the token query's
     ;; connection. A transaction makes both JdbcTemplates reuse that connection.
     ;; Use composition: Clojure proxy-super temporarily changes shared dispatch.
     :authorizations
     (reify org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
       (save [_ authorization]
         (.execute transaction
                   (reify TransactionCallback
                     (doInTransaction [_ _]
                       (check-grant-write! jdbc authorizations authorization)
                       (.save authorizations authorization)
                       nil))))
       (remove [_ authorization]
         (.remove authorizations authorization))
       (findById [_ id]
         (.execute transaction
                   (reify TransactionCallback
                     (doInTransaction [_ _] (.findById authorizations id)))))
       (findByToken [_ token token-type]
         (.execute transaction
                   (reify TransactionCallback
                     (doInTransaction [_ _] (.findByToken authorizations token token-type))))))
     :consents (JdbcOAuth2AuthorizationConsentService. jdbc clients)}))

(defonce ^:private repository-cache (atom {}))

(defn repositories
  [ds]
  (or (get @repository-cache ds)
      (locking repository-cache
        (or (get @repository-cache ds)
            (let [repos (build-repositories ds)]
              ;; SAS 1.5 reconstructs a static SQL metadata map in its constructor.
              ;; Construct once before serving requests, never during token use.
              (swap! repository-cache assoc ds repos)
              repos)))))

(defn release-repositories!
  [ds]
  (locking repository-cache (swap! repository-cache dissoc ds)))

(defn ensure-test-client!
  [ds config]
  (let [repo (:clients (repositories ds))]
    (when-not (.findByClientId repo "portal-test")
      (.save repo
             (-> (RegisteredClient/withId "portal-test")
                 (.clientId "portal-test")
                 (.clientName "Локальная проверка OIDC")
                 (.clientAuthenticationMethod ClientAuthenticationMethod/NONE)
                 (.authorizationGrantType AuthorizationGrantType/AUTHORIZATION_CODE)
                 (.redirectUri (str (:public-base-url config) "/oidc/callback"))
                 (.postLogoutRedirectUri (:public-base-url config))
                 (.scope "openid")
                 (.scope "profile")
                 (.clientSettings (-> (ClientSettings/builder)
                                      (.requireProofKey true)
                                      (.requireAuthorizationConsent false)
                                      (.build)))
                 (.tokenSettings (-> (TokenSettings/builder)
                                     (.authorizationCodeTimeToLive (Duration/ofMinutes 2))
                                     (.accessTokenTimeToLive (Duration/ofMinutes 10))
                                     (.reuseRefreshTokens false)
                                     (.build)))
                 (.build))))))

(def continuation-attribute "portal.oauth-continuation")

(defn pending-authorization [session]
  (when session
    (or (.getAttribute session continuation-attribute)
        (let [saved (.getAttribute session "SPRING_SECURITY_SAVED_REQUEST")]
          (when (and (instance? DefaultSavedRequest saved)
                     (= "/oauth2/authorize" (.getRequestURI ^DefaultSavedRequest saved)))
            ;; Reconstruct only the local authorization path. The proxy's scheme
            ;; and host need not equal the public issuer. POST parameters survive login.
            (let [encode #(URLEncoder/encode ^String % StandardCharsets/UTF_8)
                  query (str/join "&" (for [[k values] (.getParameterMap ^DefaultSavedRequest saved)
                                            value values]
                                        (str (encode k) "=" (encode value))))]
              (when (seq query) (str "/oauth2/authorize?" query))))))))

(defn- validate-interaction! [context]
  (let [req (.getAuthentication context)
        params (.getAdditionalParameters req)
        prompts (set (str/split (or (.get params "prompt") "") #" +"))
        error (cond
                (and (prompts "none") (> (count prompts) 1)) "invalid_request"
                (and (prompts "none") (:must-change-password *authorizing-session*)) "login_required"
                (or (prompts "login") (.containsKey params "max_age")) "login_required"
                (prompts "select_account") "account_selection_required"
                (prompts "consent") "consent_required")]
    (when (and (.contains (.getScopes req) "openid") error)
      ;; This runs *after* the standard redirect/scope validator. Hand the error
      ;; back to SAS so the RP receives its original state and no authorization code.
      (let [redirect (or (.getRedirectUri req) (first (.getRedirectUris (.getRegisteredClient context))))
            validated (OAuth2AuthorizationCodeRequestAuthenticationToken.
                       (.getAuthorizationUri req) (.getClientId req) (.getPrincipal req)
                       redirect (.getState req) (.getScopes req) params)]
        (.setAuthenticated validated true)
        (throw (OAuth2AuthorizationCodeRequestAuthenticationException. (OAuth2Error. error) validated))))))

(defn- http-security
  [context]
  (let [processor (reify
                   ObjectPostProcessor
                     (postProcess [_ object]
                       (.initializeBean (.getAutowireCapableBeanFactory context)
                                        object
                                        (.getName (class object)))))
        shared (doto (HashMap.) (.put ApplicationContext context))]
    (HttpSecurity. processor (AuthenticationManagerBuilder. processor) shared)))

(def session-update-query
  ;; Keep Spring's six bind parameters. Ordinary requests only touch activity
  ;; once a minute; identity/timeout changes are always written immediately.
  ;; Reads and revocations still go to PostgreSQL on every request. The persisted
  ;; idle deadline may be up to one minute earlier than the last local access.
  "WITH incoming AS (
     SELECT ?::char(36) AS session_id, ?::bigint AS last_access_time,
            ?::int AS max_inactive_interval, ?::bigint AS expiry_time,
            ?::text AS principal_name, ?::char(36) AS primary_id
   )
   UPDATE %TABLE_NAME% AS s
   SET session_id=i.session_id,
       last_access_time=GREATEST(s.last_access_time,i.last_access_time),
       max_inactive_interval=i.max_inactive_interval,
       expiry_time=i.expiry_time, principal_name=i.principal_name
   FROM incoming i
   WHERE s.primary_id=i.primary_id
     AND (s.session_id IS DISTINCT FROM i.session_id
       OR s.principal_name IS DISTINCT FROM i.principal_name
       OR s.max_inactive_interval IS DISTINCT FROM i.max_inactive_interval
       OR i.last_access_time-s.last_access_time >=
          LEAST(60000, GREATEST(0, i.max_inactive_interval::bigint*500)))")

(defn session-filter
  [ds config]
  (let [repo (JdbcIndexedSessionRepository. (JdbcTemplate. ds)
                                            (TransactionTemplate. (DataSourceTransactionManager.
                                                                   ds)))
        serializer (doto (DefaultCookieSerializer.)
                     (.setCookieName "PORTAL_SESSION")
                     (.setCookiePath "/")
                     (.setUseHttpOnlyCookie true)
                     (.setUseSecureCookie (boolean (:secure-cookies config)))
                     (.setSameSite "Lax"))
        resolver (doto (CookieHttpSessionIdResolver.) (.setCookieSerializer serializer))
        session-repo (sessions/activity-repository repo ds)
        filter (doto (SessionRepositoryFilter. session-repo) (.setHttpSessionIdResolver resolver))]
    (.setDefaultMaxInactiveInterval repo (Duration/ofSeconds (:session-timeout-seconds config)))
    (.setUpdateSessionQuery repo session-update-query)
    ;; Parallel requests may both add the same previously absent attribute.
    (.setCreateSessionAttributeQuery
     repo
     "INSERT INTO %TABLE_NAME%_ATTRIBUTES (SESSION_PRIMARY_ID, ATTRIBUTE_NAME, ATTRIBUTE_BYTES)
      VALUES (?, ?, ?) ON CONFLICT (SESSION_PRIMARY_ID, ATTRIBUTE_NAME)
      DO UPDATE SET ATTRIBUTE_BYTES=EXCLUDED.ATTRIBUTE_BYTES")
    {:filter filter :repository session-repo :resolver resolver}))

(defn build-security
  [ds config]
  (let [context (GenericApplicationContext.)
        repos (repositories ds)
        source (keys/source config false)
        decoder (OAuth2AuthorizationServerConfiguration/jwtDecoder source)
        security-repo (HttpSessionSecurityContextRepository.)
        csrf-repo (HttpSessionCsrfTokenRepository.)]
    (register! context "registeredClientRepository" (:clients repos))
    (register! context "authorizationService" (:authorizations repos))
    (register! context "authorizationConsentService" (:consents repos))
    (register! context
               "authorizationServerSettings"
               (-> (AuthorizationServerSettings/builder)
                   (.issuer (:public-base-url config))
                   (.build)))
    (register! context "jwkSource" source)
    (register! context "jwtDecoder" decoder)
    (.refresh context)
    (let [sas (OAuth2AuthorizationServerConfigurer/authorizationServer)
          matcher (.getEndpointsMatcher sas)
          request-cache (doto (HttpSessionRequestCache.)
                          (.setRequestMatcher
                           (reify RequestMatcher
                             (matches [_ req]
                               (= "/oauth2/authorize" (.getRequestURI req))))))
          oauth-http (http-security context)
          portal-http (http-security context)
          fast-http (http-security context)]
      (.securityMatcher fast-http
        (reify RequestMatcher
          (matches [_ request] (true? (.getAttribute request fast-session/marker)))))
      (.securityContext fast-http
        (customize #(.securityContextRepository % fast-session/context-repository)))
      (.csrf fast-http
        (customize #(doto %
                      (.csrfTokenRepository fast-session/csrf-repository)
                      (.csrfTokenRequestHandler (CsrfTokenRequestAttributeHandler.)))))
      (.authorizeHttpRequests fast-http (customize #(.permitAll (.anyRequest %))))
      (.anonymous fast-http (Customizer/withDefaults))
      (.servletApi fast-http (Customizer/withDefaults))
      (.securityMatcher oauth-http matcher)
      (.with oauth-http sas (customize #(.oidc % (Customizer/withDefaults))))
      (.authorizationEndpoint sas
        (customize
         #(.authenticationProviders %
             (reify java.util.function.Consumer
               (accept [_ providers]
                 (doseq [provider providers
                         :when (instance? OAuth2AuthorizationCodeRequestAuthenticationProvider provider)]
                   (.setAuthenticationValidator provider
                     (.andThen (OAuth2AuthorizationCodeRequestAuthenticationValidator.)
                               (reify java.util.function.Consumer
                                 (accept [_ context] (validate-interaction! context)))))))))))
      (.clientAuthentication
       sas
       (customize
        (fn [clients]
          (.authenticationProviders
           clients
           (reify java.util.function.Consumer
             (accept [_ providers]
               (doseq [provider providers]
                 (when (instance? org.springframework.security.oauth2.server.authorization.authentication.ClientSecretAuthenticationProvider provider)
                   (.setPasswordEncoder provider passwords/client-encoder)))))))))
      (.tokenGenerator
       sas
       (DelegatingOAuth2TokenGenerator.
        (into-array
         OAuth2TokenGenerator
         [(doto (JwtGenerator. (NimbusJwtEncoder. (keys/source config true)))
            (.setJwtCustomizer
             (reify
              OAuth2TokenCustomizer
                (customize [_ context]
                  (tolerate-clock-correction! (.getClaims context))
                  (when (= "access_token" (.getValue (.getTokenType context)))
                    (let [claims (.getClaims context)
                          client (.getRegisteredClient context)
                          organization (.getSetting (.getClientSettings client)
                                                    "portal.organization_id")]
                      (.audience claims (java.util.ArrayList. ["portal-api"]))
                      (.claim claims "token_use" "access")
                      (when organization
                        (when-not (= AuthorizationGrantType/CLIENT_CREDENTIALS
                                     (.getAuthorizationGrantType context))
                          (try (organizations/require-membership! ds
                                                                  (.getName (.getPrincipal context))
                                                                  organization)
                               (catch Exception _
                                 (throw (OAuth2AuthenticationException. "access_denied")))))
                        (.claim claims "organization_id" organization))))))))
          (OAuth2AccessTokenGenerator.) (OAuth2RefreshTokenGenerator.)])))
      (.securityContext oauth-http (customize #(.securityContextRepository % security-repo)))
      (.addFilterAfter
       oauth-http
       (proxy [OncePerRequestFilter] []
         (doFilterInternal [request response chain]
           (let [authentication (.getAuthentication (SecurityContextHolder/getContext))
                 endpoint? (= "/oauth2/authorize" (.getRequestURI request))
                 principal (when (and authentication (.isAuthenticated authentication))
                             (.getName authentication))]
             (if (and endpoint? principal (not= principal "anonymousUser"))
               (let [client-id (.getParameter request "client_id")
                     client (when client-id (.findByClientId (:clients repos) client-id))
                     organization (when client
                                    (.getSetting (.getClientSettings client)
                                                 "portal.organization_id"))
                     uid (java.util.UUID/fromString principal)
                     user (db/execute-one! ds
                            ["SELECT id,must_change_password FROM users WHERE id=? AND enabled" uid])
                     session (.getSession request false)]
                 (cond
                   (and user (:must-change-password user)
                        (not (contains? (set (str/split (or (.getParameter request "prompt") "") #" +")) "none")))
                   (do (.saveRequest request-cache request response)
                       (.setStatus response 302)
                       (.setHeader response "Location" "/login"))

                   (and user session
                        (or (nil? organization)
                            (try (organizations/require-membership! ds uid organization)
                                 (catch clojure.lang.ExceptionInfo _ false))))
                   (binding [*authorizing-session*
                             {:principal principal :id (.getId session)
                              :version (or (.getAttribute session sessions/credential-version-attribute) 0)
                              :must-change-password (:must-change-password user)}]
                     (.doFilter chain request response))

                   :else
                   (do (.setStatus response 403)
                       (.setContentType response "application/json; charset=utf-8")
                       (.write (.getWriter response)
                               "{\"error\":{\"code\":\"access_denied\",\"message\":\"Нет доступа к клиенту.\"}}"))))
               (.doFilter chain request response)))))
       SecurityContextHolderFilter)
      (.csrf oauth-http
             (customize #(.ignoringRequestMatchers % (into-array RequestMatcher [matcher]))))
      (.exceptionHandling
       oauth-http
       (customize #(.authenticationEntryPoint %
                    (reify AuthenticationEntryPoint
                      (commence [_ _ response _]
                        (.setStatus response 302)
                        (.setHeader response "Location" "/login"))))))
      (.authorizeHttpRequests oauth-http (customize #(.authenticated (.anyRequest %))))
      (.oauth2ResourceServer oauth-http (customize #(.jwt % (Customizer/withDefaults))))
      (.requestCache oauth-http (customize #(.requestCache % request-cache)))
      (.anonymous oauth-http (Customizer/withDefaults))
      (.servletApi oauth-http (Customizer/withDefaults))
      (.securityContext portal-http (customize #(.securityContextRepository % security-repo)))
      (.csrf portal-http
             (customize #(doto %
                           (.csrfTokenRepository csrf-repo)
                           (.csrfTokenRequestHandler (CsrfTokenRequestAttributeHandler.))
                           (.ignoringRequestMatchers (into-array RequestMatcher
                                                                 [(reify
                                                                   RequestMatcher
                                                                     (matches [_ request]
                                                                       (str/starts-with?
                                                                        (.getRequestURI request)
                                                                        "/api/integration/")))])))))
      (.authorizeHttpRequests portal-http (customize #(.permitAll (.anyRequest %))))
      (.anonymous portal-http (Customizer/withDefaults))
      (.servletApi portal-http (Customizer/withDefaults))
      (assoc repos
             :context context
             :security-context-repository security-repo
             :csrf-repository csrf-repo
             :filter (FilterChainProxy. (java.util.Arrays/asList
                                         (into-array
                                          org.springframework.security.web.SecurityFilterChain
                                          [(.build fast-http) (.build oauth-http) (.build portal-http)])))))))
