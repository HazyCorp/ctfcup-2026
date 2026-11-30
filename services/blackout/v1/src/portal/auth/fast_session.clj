(ns portal.auth.fast-session
  "A transactional projection for ordinary portal requests; Spring owns login,
   OAuth, CSRF validation and the canonical JDBC session attributes."
  (:require [clojure.string :as str]
            [portal.db :as db])
  (:import [java.util UUID]
           [jakarta.servlet.http HttpServletRequest HttpServletResponse]
           [org.springframework.jdbc.core JdbcTemplate]
           [org.springframework.security.core.context SecurityContext SecurityContextHolder]
           [org.springframework.security.authentication UsernamePasswordAuthenticationToken]
           [org.springframework.security.core.authority SimpleGrantedAuthority]
           [org.springframework.security.core.userdetails User]
           [org.springframework.security.web.context HttpSessionSecurityContextRepository
            RequestAttributeSecurityContextRepository]
           [org.springframework.security.web.csrf CsrfToken CsrfTokenRepository DefaultCsrfToken]
           [org.springframework.session Session]
           [org.springframework.session.web.http HttpSessionIdResolver]))

(def marker "portal.fast-session")
(def identity-attribute "portal.request-identity")
(def membership-attribute "portal.request-membership")
(def datasource-attribute "portal.request-datasource")
(def csrf-attribute "portal.request-csrf")
(def ^:private csrf-session-attribute
  "org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository.CSRF_TOKEN")
(def ^RequestAttributeSecurityContextRepository context-repository
  (RequestAttributeSecurityContextRepository.))

(defn- uuid-or-nil [value]
  (when (string? value)
    (try (UUID/fromString value) (catch IllegalArgumentException _ nil))))

(defn session-user-id [^Session session]
  (let [context (.getAttribute session HttpSessionSecurityContextRepository/SPRING_SECURITY_CONTEXT_KEY)
        authentication (when (instance? SecurityContext context)
                         (.getAuthentication ^SecurityContext context))]
    (when (and authentication (.isAuthenticated authentication))
      (uuid-or-nil (.getName authentication)))))

(defn project!
  "Must run in the same Spring transaction as JdbcIndexedSessionRepository.save.
   Attribute triggers invalidate the projection before it is rebuilt here."
  [^JdbcTemplate jdbc ^Session session uid]
  (let [token (.getAttribute session csrf-session-attribute)]
    (.update jdbc
      "INSERT INTO portal_http_sessions(primary_id,user_id,csrf_token)
       SELECT primary_id,?::uuid,? FROM spring_session WHERE session_id=?::char(36)
       ON CONFLICT(primary_id) DO UPDATE SET user_id=EXCLUDED.user_id,csrf_token=EXCLUDED.csrf_token
       WHERE (portal_http_sessions.user_id,portal_http_sessions.csrf_token)
          IS DISTINCT FROM (EXCLUDED.user_id,EXCLUDED.csrf_token)"
      (object-array [uid (when (instance? CsrfToken token) (.getToken ^CsrfToken token))
                     (.getId session)]))))

(def csrf-repository
  (reify CsrfTokenRepository
    (loadToken [_ request]
      (when-let [token (.getAttribute ^HttpServletRequest request csrf-attribute)]
        (DefaultCsrfToken. "X-CSRF-TOKEN" "_csrf" token)))
    ;; Only sessions with an existing token enter this chain. Creation and
    ;; rotation always use the canonical HttpSessionCsrfTokenRepository.
    (generateToken [_ _] (throw (IllegalStateException. "Missing projected CSRF token")))
    (saveToken [_ _ _ _] (throw (IllegalStateException. "Unexpected CSRF rotation")))))

(defn eligible?
  [^HttpServletRequest request]
  (let [path (.getRequestURI request)]
    (and (str/starts-with? path "/api/")
         ;; Reading an existing CSRF token does not mutate the canonical
         ;; session. Missing tokens still fall back to Spring's full filter.
         (or (= path "/api/auth/csrf")
             (not (str/starts-with? path "/api/auth/")))
         (not (str/starts-with? path "/api/integration/"))
         (not= path "/api/events"))))

(defn prepare!
  "Read revocation, expiry, user status and grants afresh on every request.
   Missing/legacy projections use the complete JDBC session filter until a
   canonical attribute update rebuilds the projection."
  [ds ^HttpSessionIdResolver resolver ^HttpServletRequest request ^HttpServletResponse response]
  (when (eligible? request)
    (when-let [sid (first (.resolveSessionIds resolver request))]
      (let [oid (uuid-or-nil (.getHeader request "X-Organization-Id"))
            now (System/currentTimeMillis)
            row (db/execute-one! ds
                  ["SELECT s.primary_id,s.last_access_time,s.max_inactive_interval,
                      h.csrf_token,u.id,u.email,u.display_name,u.must_change_password,
                      m.organization_id,m.all_districts,
                      m.roles,m.district_ids
                    FROM spring_session s JOIN portal_http_sessions h ON h.primary_id=s.primary_id
                    JOIN users u ON u.id=h.user_id AND u.enabled
                    LEFT JOIN memberships m ON m.user_id=u.id AND m.organization_id=? AND m.enabled
                    WHERE s.session_id=?::char(36) AND s.expiry_time>? AND h.csrf_token IS NOT NULL"
                   oid sid now])]
        (when row
          (let [threshold (min 60000 (max 0 (* 500 (long (:max-inactive-interval row)))))
                user (select-keys row [:id :email :display-name :must-change-password])
                member (when (:organization-id row)
                         {:user-id (:id row) :organization-id (:organization-id row)
                          :all-districts (:all-districts row) :roles (set (:roles row))
                          :district-ids (set (:district-ids row))})
                principal (User. (str (:id row)) "" [(SimpleGrantedAuthority. "ROLE_USER")])
                context (SecurityContextHolder/createEmptyContext)]
            (when (>= (- now (:last-access-time row)) threshold)
              (db/execute! ds
                ["UPDATE spring_session SET last_access_time=GREATEST(last_access_time,?),
                    expiry_time=GREATEST(expiry_time,?+max_inactive_interval::bigint*1000)
                  WHERE primary_id=?::char(36) AND expiry_time>? AND ?>=last_access_time+?"
                 now now (:primary-id row) now now threshold]))
            (.setAuthentication context
              (UsernamePasswordAuthenticationToken. principal nil (.getAuthorities principal)))
            (.saveContext context-repository context request response)
            (.setAttribute request marker true)
            (.setAttribute request identity-attribute user)
            (.setAttribute request membership-attribute member)
            (.setAttribute request datasource-attribute ds)
            (.setAttribute request csrf-attribute (:csrf-token row))
            true))))))
