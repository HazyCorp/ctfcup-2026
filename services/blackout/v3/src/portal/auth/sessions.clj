(ns portal.auth.sessions
  (:require [portal.auth.fast-session :as fast-session])
  (:import [org.springframework.jdbc.core JdbcTemplate]
           [org.springframework.jdbc.datasource DataSourceTransactionManager]
           [org.springframework.transaction.support TransactionTemplate TransactionCallback]
           [java.time Duration Instant]
           [org.springframework.beans.factory DisposableBean]
           [org.springframework.session Session SessionRepository FindByIndexNameSessionRepository]))

;; Spring reloads the same session when committing a response (including each
;; flush). Reuse it only within one servlet dispatch; the next request always
;; reads the database again, so revocation has no cross-request cache delay.
(def ^:dynamic *request-sessions* nil)
(def ^:dynamic *request-peer* nil)
(def credential-version-attribute "portal.credential-version")

(defn with-request-sessions [peer f]
  (binding [*request-sessions* (atom {}) *request-peer* peer] (f)))

(defn- past-lifetime? [^Session session]
  (let [interval (.getMaxInactiveInterval session)
        now (Instant/now)
        created (.getCreationTime session)]
    (or (and (not (.isNegative interval)) (not (.isBefore now (.plus created interval))))
        (and (not (.isBefore now (.plusSeconds created 600)))
             (nil? (fast-session/session-user-id session))))))

(deftype ActivitySession [^Session delegate projection-dirty]
  Session
  (getId [_] (.getId delegate))
  (changeSessionId [_]
    (reset! projection-dirty true)
    (.changeSessionId delegate))
  (getAttribute [_ name] (.getAttribute delegate name))
  (getAttributeNames [_] (.getAttributeNames delegate))
  (setAttribute [_ name value]
    (reset! projection-dirty true)
    (.setAttribute delegate name value))
  (removeAttribute [_ name]
    (reset! projection-dirty true)
    (.removeAttribute delegate name))
  (getCreationTime [_] (.getCreationTime delegate))
  (getLastAccessedTime [_] (.getLastAccessedTime delegate))
  (getMaxInactiveInterval [_] (.getMaxInactiveInterval delegate))
  (setMaxInactiveInterval [_ interval] (.setMaxInactiveInterval delegate interval))
  (isExpired [_] (or (.isExpired delegate) (past-lifetime? delegate)))
  (setLastAccessedTime [_ instant]
    ;; Leave the JDBC session clean on ordinary requests, avoiding even a no-op
    ;; UPDATE transaction. Attributes, rotation and timeout changes remain dirty.
    ;; No session is cached: reads and revocation still consult PostgreSQL.
    (let [elapsed (.toMillis (Duration/between (.getLastAccessedTime delegate) instant))
          interval (.toMillis (.getMaxInactiveInterval delegate))
          threshold (min 60000 (max 0 (quot interval 2)))]
      (when (>= elapsed threshold)
        (.setLastAccessedTime delegate instant)))))

(defn admission-limited? [error]
  (loop [cause error]
    (when cause
      (or (and (instance? java.sql.SQLException cause) (= "P0829" (.getSQLState ^java.sql.SQLException cause)))
          (recur (.getCause ^Throwable cause))))))

(defn activity-repository
  [repository ds]
  (let [wrap #(when (and % (not (past-lifetime? %))) (ActivitySession. % (atom false)))
        jdbc (JdbcTemplate. ds)
        transaction (TransactionTemplate. (DataSourceTransactionManager. ds))]
    (reify
      FindByIndexNameSessionRepository
      (createSession [_] (wrap (.createSession ^SessionRepository repository)))
      (findById [_ id]
        (if (and *request-sessions* (contains? @*request-sessions* id))
          (get @*request-sessions* id)
          (let [session (wrap (.findById ^SessionRepository repository id))]
            (when *request-sessions* (swap! *request-sessions* assoc id session))
            session)))
      (save [_ session]
        (let [delegate (.-delegate ^ActivitySession session)
              dirty (.-projection-dirty ^ActivitySession session)]
          (if @dirty
            (do (.execute transaction
                  (reify TransactionCallback
                    (doInTransaction [_ _]
                      (let [uid (fast-session/session-user-id delegate)]
                        ;; Password rotation locks the same user before deleting sessions.
                        ;; Pre-migration credentials and sessions both start at version zero.
                        (when (and uid
                                   (empty? (.queryForList jdbc
                                             "SELECT 1 FROM users WHERE id=? AND enabled
                                                AND credential_version=? FOR SHARE"
                                             (object-array [uid (or (.getAttribute delegate credential-version-attribute) 0)]))))
                          (throw (ex-info "Учётные данные изменились. Повторите вход."
                                          {:status 401 :code :credentials_changed})))
                        (when (and (nil? uid) *request-peer*)
                          (.queryForList jdbc "SELECT set_config('portal.session_peer',?,true)"
                                         (object-array [*request-peer*])))
                        (.save ^SessionRepository repository delegate)
                        (fast-session/project! jdbc delegate uid)
                        nil))))
                (reset! dirty false))
            ;; An unchanged canonical session needs no projection transaction.
            ;; The delegate still persists activity/timeout changes when needed.
            (.save ^SessionRepository repository delegate))
          (when *request-sessions*
            ;; Rotation must not make an old cookie resolve to the new ID.
            (swap! *request-sessions*
              (fn [cached]
                (into {} (map (fn [[id value]]
                                [id (when (and value (= id (.getId ^Session value))) value)])) cached))))))
      (deleteById [_ id]
        (.deleteById ^SessionRepository repository id)
        (when *request-sessions* (swap! *request-sessions* assoc id nil)))
      (findByIndexNameAndIndexValue [_ index value]
        (into {} (keep (fn [[id session]] (when-let [live (wrap session)] [id live])))
              (.findByIndexNameAndIndexValue ^FindByIndexNameSessionRepository repository index value)))
      DisposableBean
      (destroy [_] (.destroy ^DisposableBean repository)))))
