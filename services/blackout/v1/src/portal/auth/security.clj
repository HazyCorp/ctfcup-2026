(ns portal.auth.security
  (:require [clojure.java.io :as io] [portal.auth.keys :as keys] [portal.db :as db] [portal.organizations.service :as organizations] [clojure.string :as str])
  (:import [com.fasterxml.jackson.databind ObjectMapper MapperFeature]
           [com.fasterxml.jackson.databind.module SimpleModule]
           [com.fasterxml.jackson.datatype.jsr310.ser InstantSerializer]
           [com.fasterxml.jackson.datatype.jsr310.deser InstantDeserializer]
           [java.time Instant]
           [org.springframework.security.jackson2 SecurityJackson2Modules]
           [org.springframework.security.oauth2.server.authorization.jackson2 OAuth2AuthorizationServerJackson2Module]
           [org.springframework.security.oauth2.server.authorization.client JdbcRegisteredClientRepository$RegisteredClientRowMapper JdbcRegisteredClientRepository$RegisteredClientParametersMapper]
           [org.springframework.security.oauth2.server.authorization JdbcOAuth2AuthorizationService$OAuth2AuthorizationRowMapper JdbcOAuth2AuthorizationService$OAuth2AuthorizationParametersMapper]
           [com.nimbusds.jose.jwk JWKSet RSAKey]
           [com.nimbusds.jose.jwk.source ImmutableJWKSet]
           [java.time Duration]
           [java.util HashMap ArrayList]
           [org.springframework.context.support GenericApplicationContext]
           [org.springframework.context ApplicationContext]
           [org.springframework.jdbc.core JdbcTemplate]
           [org.springframework.jdbc.datasource DataSourceTransactionManager]
           [org.springframework.transaction.support TransactionTemplate]
           [org.springframework.security.config Customizer ObjectPostProcessor]
           [org.springframework.security.config.annotation.authentication.builders AuthenticationManagerBuilder]
           [org.springframework.security.config.annotation.web.builders HttpSecurity]
           [org.springframework.security.oauth2.server.authorization.config.annotation.web.configurers OAuth2AuthorizationServerConfigurer]
           [org.springframework.security.oauth2.server.authorization.config.annotation.web.configuration OAuth2AuthorizationServerConfiguration]
           [org.springframework.security.oauth2.server.authorization JdbcOAuth2AuthorizationService JdbcOAuth2AuthorizationConsentService]
           [org.springframework.security.oauth2.server.authorization.client JdbcRegisteredClientRepository RegisteredClient]
           [org.springframework.security.oauth2.server.authorization.settings AuthorizationServerSettings ClientSettings TokenSettings]
           [org.springframework.security.oauth2.server.authorization.token JwtGenerator OAuth2AccessTokenGenerator OAuth2RefreshTokenGenerator DelegatingOAuth2TokenGenerator OAuth2TokenGenerator OAuth2TokenCustomizer]
           [org.springframework.security.oauth2.jwt NimbusJwtEncoder]
           [org.springframework.security.oauth2.core AuthorizationGrantType ClientAuthenticationMethod]
           [org.springframework.security.web FilterChainProxy]
           [org.springframework.security.web.authentication LoginUrlAuthenticationEntryPoint]
           [org.springframework.security.web.context HttpSessionSecurityContextRepository SecurityContextHolderFilter]
           [org.springframework.security.core.context SecurityContextHolder]
           [org.springframework.web.filter OncePerRequestFilter]
           [org.springframework.security.oauth2.core OAuth2AuthenticationException]
           [org.springframework.security.web.csrf HttpSessionCsrfTokenRepository CsrfTokenRequestAttributeHandler]
           [org.springframework.security.web.util.matcher RequestMatcher]
           [org.springframework.session.jdbc JdbcIndexedSessionRepository]
           [org.springframework.session.web.http SessionRepositoryFilter CookieHttpSessionIdResolver DefaultCookieSerializer]))

(defn customize [f] (reify Customizer (customize [_ x] (f x))))
(defn register! [context name bean]
  (.registerSingleton (.getBeanFactory context) name bean)
  bean)

(defn persistence-mapper []
  (doto (ObjectMapper.)
    (.registerModules (into [] (remove #(= "com.fasterxml.jackson.datatype.jsr310.JavaTimeModule" (.getName (class %))))
                            (SecurityJackson2Modules/getModules (.getContextClassLoader (Thread/currentThread)))))
    (.registerModule (doto (SimpleModule. "portal-java-time")
                       (.addSerializer Instant InstantSerializer/INSTANCE)
                       (.addDeserializer Instant InstantDeserializer/INSTANT)))
    (.registerModule (OAuth2AuthorizationServerJackson2Module.))
    ;; Jackson can't see java.time fields on JDK 21; we add the SAS mixin for Duration
    ;; but handle Instant ourselves in a helper.
    (.configure MapperFeature/INFER_PROPERTY_MUTATORS false)))

(defn repositories [ds]
  (let [jdbc (JdbcTemplate. ds)
        mapper (persistence-mapper)
        clients (doto (JdbcRegisteredClientRepository. jdbc)
                  (.setRegisteredClientRowMapper (doto (JdbcRegisteredClientRepository$RegisteredClientRowMapper.) (.setObjectMapper mapper)))
                  (.setRegisteredClientParametersMapper (doto (JdbcRegisteredClientRepository$RegisteredClientParametersMapper.) (.setObjectMapper mapper))))
        authorizations (doto (JdbcOAuth2AuthorizationService. jdbc clients)
                         (.setAuthorizationRowMapper (doto (JdbcOAuth2AuthorizationService$OAuth2AuthorizationRowMapper. clients) (.setObjectMapper mapper)))
                         (.setAuthorizationParametersMapper (doto (JdbcOAuth2AuthorizationService$OAuth2AuthorizationParametersMapper.) (.setObjectMapper mapper))))]
    {:clients clients :authorizations authorizations
     :consents (JdbcOAuth2AuthorizationConsentService. jdbc clients)}))

(defn ensure-test-client! [ds config]
  (let [repo (:clients (repositories ds))]
    (when-not (.findByClientId repo "portal-test")
      (.save repo
             (-> (RegisteredClient/withId "portal-test")
                 (.clientId "portal-test") (.clientName "Локальная проверка OIDC")
                 (.clientAuthenticationMethod ClientAuthenticationMethod/NONE)
                 (.authorizationGrantType AuthorizationGrantType/AUTHORIZATION_CODE)
                 (.redirectUri (str (:public-base-url config) "/oidc/callback"))
                 (.postLogoutRedirectUri (:public-base-url config))
                 (.scope "openid") (.scope "profile")
                 (.clientSettings (-> (ClientSettings/builder) (.requireProofKey true)
                                      (.requireAuthorizationConsent false) (.build)))
                 (.tokenSettings (-> (TokenSettings/builder)
                                     (.authorizationCodeTimeToLive (Duration/ofMinutes 2))
                                     (.accessTokenTimeToLive (Duration/ofMinutes 10))
                                     (.reuseRefreshTokens false) (.build)))
                 (.build))))))

(defn- http-security [context]
  (let [processor (reify ObjectPostProcessor
                    (postProcess [_ object]
                      (.initializeBean (.getAutowireCapableBeanFactory context) object (.getName (class object)))))
        shared (doto (HashMap.) (.put ApplicationContext context))]
    (HttpSecurity. processor (AuthenticationManagerBuilder. processor) shared)))

(defn session-filter [ds config]
  (let [repo (JdbcIndexedSessionRepository. (JdbcTemplate. ds)
                                           (TransactionTemplate. (DataSourceTransactionManager. ds)))
        serializer (doto (DefaultCookieSerializer.)
                     (.setCookieName "PORTAL_SESSION")
                     (.setCookiePath "/")
                     (.setUseHttpOnlyCookie true)
                     (.setUseSecureCookie (boolean (:secure-cookies config)))
                     (.setSameSite "Lax"))
        resolver (doto (CookieHttpSessionIdResolver.) (.setCookieSerializer serializer))
        filter (doto (SessionRepositoryFilter. repo) (.setHttpSessionIdResolver resolver))]
    (.setDefaultMaxInactiveInterval repo (Duration/ofSeconds (:session-timeout-seconds config)))
    {:filter filter :repository repo}))

(defn build-security [ds config]
  (let [context (GenericApplicationContext.)
        repos (repositories ds)
        source (keys/source config false)
        decoder (OAuth2AuthorizationServerConfiguration/jwtDecoder source)
        security-repo (HttpSessionSecurityContextRepository.)
        csrf-repo (HttpSessionCsrfTokenRepository.)]
    (register! context "registeredClientRepository" (:clients repos))
    (register! context "authorizationService" (:authorizations repos))
    (register! context "authorizationConsentService" (:consents repos))
    (register! context "authorizationServerSettings"
               (-> (AuthorizationServerSettings/builder) (.issuer (:public-base-url config)) (.build)))
    (register! context "jwkSource" source)
    (register! context "jwtDecoder" decoder)
    (.refresh context)
    (let [sas (OAuth2AuthorizationServerConfigurer/authorizationServer)
          matcher (.getEndpointsMatcher sas)
          oauth-http (http-security context)
          portal-http (http-security context)]
      (.securityMatcher oauth-http matcher)
      (.with oauth-http sas (customize #(.oidc % (Customizer/withDefaults))))
      (.tokenGenerator sas
        (DelegatingOAuth2TokenGenerator.
         (into-array OAuth2TokenGenerator
           [(doto (JwtGenerator. (NimbusJwtEncoder. (keys/source config true)))
              (.setJwtCustomizer
               (reify OAuth2TokenCustomizer
                 (customize [_ context]
                   (when (= "access_token" (.getValue (.getTokenType context)))
                     (let [claims (.getClaims context)
                           client (.getRegisteredClient context)
                           organization (.getSetting (.getClientSettings client) "portal.organization_id")]
                       (.audience claims (java.util.ArrayList. ["portal-api"]))
                       (.claim claims "token_use" "access")
                       (when organization
                         (when-not (= AuthorizationGrantType/CLIENT_CREDENTIALS (.getAuthorizationGrantType context))
                           (try (organizations/require-membership! ds (.getName (.getPrincipal context)) organization)
                                (catch Exception _ (throw (OAuth2AuthenticationException. "access_denied")))))
                         (.claim claims "organization_id" organization))))))))
            (OAuth2AccessTokenGenerator.) (OAuth2RefreshTokenGenerator.)])))
      (.securityContext oauth-http (customize #(.securityContextRepository % security-repo)))
      (.addFilterAfter oauth-http
        (proxy [OncePerRequestFilter] []
          (doFilterInternal [request response chain]
            (let [authentication (.getAuthentication (SecurityContextHolder/getContext))
                  endpoint? (= "/oauth2/authorize" (.getRequestURI request))
                  principal (when (and authentication (.isAuthenticated authentication)) (.getName authentication))]
              (if (and endpoint? principal (not= principal "anonymousUser"))
                (let [client-id (.getParameter request "client_id")
                      client (when client-id (.findByClientId (:clients repos) client-id))
                      organization (when client (.getSetting (.getClientSettings client) "portal.organization_id"))
                      allowed? (try
                                 (let [id (java.util.UUID/fromString principal)
                                       user (db/execute-one! ds ["SELECT id,must_change_password FROM users WHERE id=? AND enabled" id])]
                                   (and user (not (:must-change-password user))
                                        (or (nil? organization) (organizations/require-membership! ds id organization))))
                                 (catch Exception _ false))]
                  (if allowed?
                    (.doFilter chain request response)
                    (do (.setStatus response 403)
                        (.setContentType response "application/json; charset=utf-8")
                        (.write (.getWriter response) "{\"error\":{\"code\":\"access_denied\",\"message\":\"Нет доступа к клиенту либо требуется смена пароля.\"}}"))))
                (.doFilter chain request response)))))
        SecurityContextHolderFilter)

      (.csrf oauth-http (customize #(.ignoringRequestMatchers % (into-array RequestMatcher [matcher]))))
      (.exceptionHandling oauth-http (customize #(.authenticationEntryPoint % (LoginUrlAuthenticationEntryPoint. "/login"))))
      (.authorizeHttpRequests oauth-http (customize #(.authenticated (.anyRequest %))))
      (.oauth2ResourceServer oauth-http (customize #(.jwt % (Customizer/withDefaults))))
      (.requestCache oauth-http (Customizer/withDefaults))
      (.anonymous oauth-http (Customizer/withDefaults))
      (.servletApi oauth-http (Customizer/withDefaults))
      (.securityContext portal-http (customize #(.securityContextRepository % security-repo)))
      (.csrf portal-http (customize #(doto % (.csrfTokenRepository csrf-repo)
                                      (.csrfTokenRequestHandler (CsrfTokenRequestAttributeHandler.))
                                      (.ignoringRequestMatchers
                                       (into-array RequestMatcher
                                         [(reify RequestMatcher
                                            (matches [_ request]
                                              (str/starts-with? (.getRequestURI request) "/api/integration/")))])))))
      (.authorizeHttpRequests portal-http (customize #(.permitAll (.anyRequest %))))
      (.anonymous portal-http (Customizer/withDefaults))
      (.servletApi portal-http (Customizer/withDefaults))
      (assoc repos :context context :security-context-repository security-repo
             :csrf-repository csrf-repo
             :filter (FilterChainProxy. (java.util.Arrays/asList (into-array org.springframework.security.web.SecurityFilterChain
                                                                                         [(.build oauth-http) (.build portal-http)])))))))
