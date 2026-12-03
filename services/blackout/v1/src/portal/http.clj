(ns portal.http
  (:require [clojure.string :as str]
            [portal.db :as db]
            [portal.auth.security :as security]
            [portal.auth.fast-session :as fast-session]
            [portal.auth.sessions :as sessions]
            [portal.http.codec :as codec]
            [portal.http.ingress :as ingress]
            [portal.http.routes :as routes]
            [portal.http.startup :as startup]
            [portal.logging :as log])
  (:import [org.eclipse.jetty.server Server ServerConnector]
           [org.eclipse.jetty.util.thread QueuedThreadPool]
           [org.eclipse.jetty.ee10.servlet ServletContextHandler ServletHolder FilterHolder]
           [jakarta.servlet DispatcherType Filter FilterChain]
           [jakarta.servlet.http HttpServlet HttpServletRequest HttpServletResponse]
           [java.util EnumSet]))

;; Keep the HTTP entry points available to callers while the implementation
;; lives in modules for routing, serialization and startup.

(def wire-data codec/wire-data)

(def error-response codec/error-response)

(def handler routes/handler)

(def startup-labels startup/startup-labels)

(def startup-response startup/startup-response)

(defn start!
  [config]
  (let [ds (db/datasource config)
        config (assoc config :readiness (atom nil))
        runtime (atom {:phase "initializing"})
        filter-config (atom nil)
        servlet
        (proxy [HttpServlet] []
          (service [request response]
            (try (let [ring-request (codec/servlet-request request response)
                       state @runtime
                       result (if-let [app (:app state)]
                                (app (codec/parse-json ring-request))
                                (startup-response ring-request state))]
                   (codec/write-response! response result))
                 (catch clojure.lang.ExceptionInfo e
                   (let [{:keys [status code message]} (ex-data e)]
                     (codec/write-response! response
                                            (error-response (or status 400)
                                                            (or code :invalid_request)
                                                            (or message (.getMessage e)))))))))
        server (Server. (QueuedThreadPool. 128 8))
        connector (doto (ServerConnector. server) (.setPort (:port config)) (.setAcceptQueueSize 1024))
        context (doto (ServletContextHandler. ServletContextHandler/SESSIONS)
                  (.setContextPath "/")
                  (.setMaxFormContentSize ingress/form-limit)
                  (.setMaxFormKeys ingress/form-fields-limit))
        dispatches (EnumSet/of DispatcherType/REQUEST DispatcherType/ASYNC DispatcherType/ERROR)
        initialize (Thread.
                    #(try (startup/initialize-runtime! ds config runtime filter-config)
                          (catch InterruptedException _ nil)
                          (catch Exception e
                            (swap! runtime assoc :phase "failed" :error-code (.getName (class e)))
                            (log/log! {:level "ERROR"
                                       :event "runtime_initialization_failed"
                                       :error_code (.getName (class e))})))
                    "portal-initialization")]
    (.addConnector server connector)
    (.addFilter
     context
     (FilterHolder.
      (reify
       Filter
         (init [_ cfg] (reset! filter-config cfg))
         (destroy [_]
           (swap! (:readiness config) assoc :closed? true)
           (.interrupt initialize)
           (doseq [key [:sessions :security]]
             (when-let [filter (get-in @runtime [key :filter])] (.destroy ^Filter filter))))
         (doFilter [_ request response chain]
           (try (let [state @runtime
                      path (.getRequestURI ^HttpServletRequest request)]
                  ;; Cookie-authenticated representations can vary at the same URL.
                  (when (or (str/starts-with? path "/api/")
                            (contains? #{"/userinfo" "/oauth2/authorize" "/oauth2/token"
                                         "/oauth2/introspect" "/oauth2/revoke"} path))
                    (.setHeader ^HttpServletResponse response "Cache-Control" "private, no-store"))
                  (if-let [session-filter (get-in state [:sessions :filter])]
                    (if (fast-session/prepare! ds (get-in state [:sessions :resolver]) request response)
                      (.doFilter ^Filter (get-in state [:security :filter]) request response chain)
                      (sessions/with-request-sessions (.getRemoteAddr request)
                        #(.doFilter
                          ^Filter session-filter request response
                          (reify FilterChain
                            (doFilter [_ req res]
                              (.doFilter ^Filter (get-in state [:security :filter]) req res chain))))))
                    ;; Serve the startup page while initializing; there is a brief
                    ;; window after ready where requests skip the session filter.
                    (codec/write-response!
                     response
                     (startup-response (codec/servlet-request request response) state))))
                ;; SessionRepositoryFilter can detect a password change while
                ;; saving the response, after the application handler has returned.
                (catch Exception e
                  (log/log!
                   {:level "ERROR" :event "request_failed" :error_code (.getName (class e))
                    :error_frames (mapv str (take 12 (.getStackTrace e)))})
                  (if (.isCommitted response)
                    (throw e)
                    (do
                      (.reset response)
                      (.setHeader ^HttpServletResponse response "Cache-Control" "private, no-store")
                      (codec/write-response!
                        response
                        (cond
                          (sessions/admission-limited? e)
                          (error-response 429 :session_limit "Слишком много новых сеансов. Повторите позже.")
                          (= :credentials_changed (:code (ex-data e)))
                          (error-response 401 :credentials_changed "Учётные данные изменились. Повторите вход.")
                          :else (error-response 500 :internal_error "Не удалось выполнить запрос."))))))))))
     "/*"
     dispatches)
    (.addServlet context (ServletHolder. servlet) "/")
    (.setHandler server (ingress/handler context))
    (.start server)
    (.setDaemon initialize true)
    (.start initialize)
    {:server server
     :datasource ds
     :runtime runtime
     :initializer initialize}))

(defn run!
  [config _args]
  (let [{:keys [server datasource initializer]} (start! config)]
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. #(do (.interrupt initializer)
                                    (.stop server)
                                    (security/release-repositories! datasource)
                                    (.close datasource))))
    ;; v1 runs only the api mode (no worker/ingest), so nothing else invokes the
    ;; retention prune. Drive it here or expired flagstore/session state grows
    ;; without bound (v2 does this from ingest, v3 from the jobs module).
    (let [maintenance (Thread.
                       (fn []
                         (try
                           (loop []
                             (Thread/sleep 60000)
                             (try
                               (db/execute! datasource ["SELECT portal_prune_expired_state()"])
                               (catch Exception e
                                 (log/log! {:level "WARN"
                                            :event "maintenance_failed"
                                            :error_code (.getName (class e))})))
                             (recur))
                           (catch InterruptedException _ nil)))
                       "portal-maintenance")]
      (.setDaemon maintenance true)
      (.start maintenance))
    (log/log! {:event "api_listening" :port (:port config)})
    (.join server)))
