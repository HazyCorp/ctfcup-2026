(ns portal.http
  (:require [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [reitit.ring :as ring]
            [ring.util.response :as response]
            [ring.middleware.params :refer [wrap-params]]
            [ring.middleware.content-type :refer [wrap-content-type]]
            [portal.auth :as auth]
            [portal.auth.security :as security]
            [portal.db :as db]
            [portal.telemetry.store :as telemetry]
            [portal.health :as health]
            [portal.logging :as log])
  (:import [org.eclipse.jetty.server Server ServerConnector]
           [org.eclipse.jetty.ee10.servlet ServletContextHandler ServletHolder FilterHolder]
           [jakarta.servlet DispatcherType Filter FilterChain]
           [jakarta.servlet.http HttpServlet]
           [java.io InputStream File]
           [java.net URL]
           [java.util UUID EnumSet]
           [java.time Instant LocalDate OffsetDateTime]
           [org.springframework.security.web.csrf CsrfToken]))

(defn wire-data [value]
  (walk/postwalk
   (fn [v] (cond
             (map? v) (into {} (map (fn [[k x]] [(if (keyword? k) (str/replace (name k) "-" "_") (str k)) x])) v)
             (or (instance? UUID v) (instance? Instant v) (instance? LocalDate v)
                 (instance? OffsetDateTime v)) (str v)
             :else v)) value))

(defn error-response [status code message]
  {:status status :body {:error {:code (name code) :message message}}})

(defn- optional-routes [ds config]
  (mapcat (fn [[resource symbol]]
            (if (io/resource resource) ((requiring-resolve symbol) ds config) []))
          [["portal/auth/integrations.clj" 'portal.auth.integrations/routes]
           ["portal/observability.clj" 'portal.observability/routes]
           ["portal/auth/management.clj" 'portal.auth.management/routes]
           ["portal/domain.clj" 'portal.domain/routes]
           ["portal/messaging/service.clj" 'portal.messaging.service/routes]
           ["portal/files/service.clj" 'portal.files.service/routes]]))

(defn handler [ds config]
  (let [router (ring/router
                (into (vec (auth/routes ds config))
                      (concat
                       [["/health/live" {:get (fn [_] {:status 200 :body {:status "alive"}})}]
                        ["/health/ready" {:get (fn [_] (health/check ds config))}]
                        ["/api/diagnostics" {:get (fn [request] (auth/require-user! request) (health/check ds config))}]]
                       (optional-routes ds config))))
        fallback (fn [request]
                   (if (str/starts-with? (:uri request) "/api/")
                     (error-response 404 :not_found "Ресурс не найден.")
                     (or (response/resource-response (subs (:uri request) 1) {:root "public"})
                         (some-> (response/resource-response "index.html" {:root "public"})
                                 (response/content-type "text/html; charset=utf-8"))
                         {:status 503 :headers {"Content-Type" "text/html; charset=utf-8"}
                          :body "<!doctype html><html lang=ru><meta charset=utf-8><title>Диспетчерская</title><h1>Диспетчерская</h1><p>Интерфейс собирается. Проверка готовности: /health/ready</p></html>"})))
        dispatch (ring/ring-handler router fallback)]
    (fn [request]
      (try
        (let [identity (auth/identity-from-context ds)
              request (assoc request :identity identity)
              mutation? (contains? #{:post :put :patch :delete} (:request-method request))
              origin (get-in request [:headers "origin"])]
          (when (and mutation? origin (not= (:public-base-url config) origin))
            (auth/failure 403 :invalid_origin "Источник запроса не разрешён."))
          (when (and (:must-change-password identity) (str/starts-with? (:uri request) "/api/")
                     (not (contains? #{"/api/me" "/api/auth/csrf" "/api/auth/password" "/api/auth/logout" "/api/sessions"} (:uri request))))
            (auth/failure 403 :password_change_required "Необходимо сменить первоначальный пароль."))
          (dispatch request))
        (catch clojure.lang.ExceptionInfo e
          (let [{:keys [status code message]} (ex-data e)]
            (error-response (or status 400) (or code :invalid_request) (or message (.getMessage e)))))
        (catch org.postgresql.util.PSQLException e
          (if (= "23505" (.getSQLState e))
            (error-response 409 :conflict "Запись уже существует или была изменена другим пользователем.")
            (do (binding [*out* *err*] (log/log! {:level "ERROR" :event "sql_error" :error_code (.getSQLState e)}))
                (error-response 503 :database_unavailable "Не удалось сохранить данные. Повторите запрос."))))
        (catch Exception e
          (binding [*out* *err*]
            (log/log! {:level "ERROR" :event "request_failed" :error_code (.getName (class e))}))
          (error-response 500 :internal_error "Не удалось выполнить запрос."))))))

(defn- servlet-request [request response]
  {:server-port (.getServerPort request)
   :server-name (.getServerName request)
   :remote-addr (.getRemoteAddr request)
   :uri (.getRequestURI request)
   :query-string (.getQueryString request)
   :scheme (keyword (.getScheme request))
   :request-method (keyword (str/lower-case (.getMethod request)))
   :headers (into {} (map (fn [k] [(str/lower-case k) (.getHeader request k)])) (enumeration-seq (.getHeaderNames request)))
   :content-type (.getContentType request)
   :content-length (.getContentLengthLong request)
   :character-encoding (.getCharacterEncoding request)
   :body (.getInputStream request)
   :servlet-request request :servlet-response response})

(defn- parse-json [request]
  (if (and (not= "/api/files" (:uri request)) (str/starts-with? (or (:content-type request) "") "application/json"))
    (let [bytes (.readNBytes ^InputStream (:body request) 1048577)]
      (when (> (alength bytes) 1048576) (auth/failure 413 :request_too_large "Запрос слишком большой."))
      (try (assoc request :body-params (json/parse-string (String. bytes "UTF-8") true))
           (catch Exception _ (auth/failure 400 :invalid_json "Некорректный JSON."))))
    request))

(defn- write-response! [servlet-response {:keys [status headers body]}]
  (.setStatus servlet-response (or status 200))
  (doseq [[k v] headers] (.setHeader servlet-response k (str v)))
  (.setHeader servlet-response "X-Content-Type-Options" "nosniff")
  (.setHeader servlet-response "Referrer-Policy" "same-origin")
  (.setHeader servlet-response "X-Frame-Options" "SAMEORIGIN")
  (cond
    (or (map? body) (vector? body))
    (do (.setContentType servlet-response "application/json; charset=utf-8")
        (.write (.getWriter servlet-response) (json/generate-string (wire-data body))))
    (string? body) (.write (.getWriter servlet-response) body)
    (instance? InputStream body) (with-open [in body] (io/copy in (.getOutputStream servlet-response)))
    (instance? File body) (with-open [in (io/input-stream body)] (io/copy in (.getOutputStream servlet-response)))
    (instance? URL body) (with-open [in (io/input-stream body)] (io/copy in (.getOutputStream servlet-response)))
    (nil? body) nil
    :else (.write (.getWriter servlet-response) (str body))))

(def startup-labels
  [[:postgres "База приложения и миграции"]
   [:telemetry-history "История телеметрии и миграции"]
   [:seed "Демонстрационные данные и OIDC-клиент"]
   [:bootstrap "Подготовка хранилища и очередей"]
   [:garage "Хранилище вложений"]
   [:nats "Очереди событий"]
   [:temporal-worker "Обработчик длительных процессов"]])

(defn startup-response [request state]
  (let [phase (:phase state) checks (:checks state)]
    (case (:uri request)
      "/health/live" {:status 200 :body {:status "alive" :phase phase}}
      "/health/ready" {:status 503 :body {:status (if (= phase "failed") "failed" "starting") :phase phase :dependencies checks}}
      (if (str/starts-with? (:uri request) "/api/")
        (error-response 503 :starting "Портал запускается. Повторите запрос через несколько секунд.")
        {:status 503 :headers {"Content-Type" "text/html; charset=utf-8" "Retry-After" "3" "Cache-Control" "no-store"}
         :body (str "<!doctype html><html lang=ru><meta charset=utf-8><meta name=viewport content='width=device-width, initial-scale=1'><meta http-equiv=refresh content=3>"
                    "<title>Запуск диспетчерской</title><style>body{font:18px system-ui;background:#edf2ef;color:#16342d;margin:8vh auto;padding:24px;max-width:680px}h1{font-size:32px}p{line-height:1.6}ul{padding:0;list-style:none}li{display:flex;justify-content:space-between;gap:18px;border-bottom:1px solid #ccd8d2;padding:10px 0}span{white-space:nowrap;font-size:15px}</style>"
                    "<h1>Диспетчерская запускается</h1><p>Подготавливаем данные, хранилище файлов и обработчики процессов. Страница обновится автоматически.</p><ul>"
                    (apply str (for [[key label] startup-labels]
                                 (str "<li>" label "<span>" (if (= "ready" (get checks key)) "Готово" "Ожидание") "</span></li>")))
                    "</ul>"
                    (when (= phase "security") "<p>Подключаем защищённый кабинет и серверные сессии.</p>")
                    (when (= phase "failed") "<p>Инициализация не завершилась за отведённое время. Проверьте состояние контейнеров bootstrap и перезапустите API после устранения причины.</p>")
                    "</html>")}))))

(defn- startup-checks [ds history-ds config]
  (let [app-schema? (db/migrations-current? ds)
        history-schema? (db/migrations-current? history-ds "history-migrations/index.edn")
        seed? (and app-schema?
                   (try (boolean (db/execute-one! ds ["SELECT phase FROM bootstrap_state WHERE phase='seed-ready'"]))
                        (catch Exception _ false)))
        prerequisites? (and app-schema? history-schema? seed?)
        dependencies (when prerequisites? (try (health/check ds config) (catch Exception _ nil)))
        checks (merge (zipmap (map first startup-labels) (repeat "waiting"))
                      {:postgres (if app-schema? "ready" "waiting")
                       :telemetry-history (if history-schema? "ready" "waiting")
                       :seed (if seed? "ready" "waiting")}
                      (get-in dependencies [:body :dependencies]))]
    {:ready? (and prerequisites? (= 200 (:status dependencies))) :checks checks}))

(defn- initialize-runtime! [ds history-ds config runtime filter-config]
  (let [deadline (+ (System/currentTimeMillis)
                    (long (or (:startup-timeout-ms config)
                              (* 1000 (Long/parseLong (or (System/getenv "STARTUP_TIMEOUT_SECONDS") "900"))))))]
    (loop []
      (let [{:keys [ready? checks]} (startup-checks ds history-ds config)
            _ (swap! runtime assoc :checks checks :phase (if ready? "security" "initializing"))
            initialized?
            (when (and ready? (< (System/currentTimeMillis) deadline))
              (try
                (let [security (security/build-security ds config)
                      sessions (security/session-filter ds config)
                      app (wrap-content-type (wrap-params (handler ds config)))]
                  (.init ^Filter (:filter sessions) @filter-config)
                  (.init ^Filter (:filter security) @filter-config)
                  (reset! runtime {:phase "ready" :checks checks :security security :sessions sessions :app app})
                  (log/log! {:event "portal_ready" :port (:port config)})
                  true)
                (catch Exception e
                  (swap! runtime assoc :error-code (.getName (class e)))
                  (log/log! {:level "ERROR" :event "runtime_initialization_retry" :error_code (.getName (class e))})
                  false)))]
        (when-not initialized?
          (if (< (System/currentTimeMillis) deadline)
            (do (Thread/sleep 1000) (recur))
            (do (swap! runtime assoc :phase "failed" :error-code "startup_timeout")
                (log/log! {:level "ERROR" :event "runtime_initialization_timeout" :error_code "startup_timeout"}))))))))

(defn start! [config]
  (let [ds (db/datasource config)
        history-ds (telemetry/datasource config)
        config (assoc config :telemetry-datasource history-ds)
        runtime (atom {:phase "initializing"})
        filter-config (atom nil)
        servlet (proxy [HttpServlet] []
                  (service [request response]
                    (try
                      (let [started (System/nanoTime)
                            ring-request (servlet-request request response)
                            state @runtime
                            result (if-let [app (:app state)]
                                     (app (parse-json ring-request))
                                     (startup-response ring-request state))]
                        (when-let [track (find-var 'portal.observability/track!)]
                          (track (or (:status result) 200) (/ (- (System/nanoTime) started) 1000000.0)))
                        (write-response! response result))
                      (catch clojure.lang.ExceptionInfo e
                        (let [{:keys [status code message]} (ex-data e)]
                          (write-response! response (error-response (or status 400) (or code :invalid_request) (or message (.getMessage e)))))))))
        server (Server.)
        connector (doto (ServerConnector. server) (.setPort (:port config)))
        context (doto (ServletContextHandler. ServletContextHandler/SESSIONS) (.setContextPath "/"))
        dispatches (EnumSet/of DispatcherType/REQUEST DispatcherType/ASYNC DispatcherType/ERROR)
        initialize (Thread. #(try (initialize-runtime! ds history-ds config runtime filter-config)
                                  (catch InterruptedException _ nil)
                                  (catch Exception e
                                    (swap! runtime assoc :phase "failed" :error-code (.getName (class e)))
                                    (log/log! {:level "ERROR" :event "runtime_initialization_failed" :error_code (.getName (class e))})))
                            "portal-initialization")]
    (.addConnector server connector)
    (.addFilter context
                (FilterHolder.
                 (reify Filter
                   (init [_ cfg] (reset! filter-config cfg))
                   (destroy [_]
                     (.interrupt initialize)
                     (doseq [key [:sessions :security]]
                       (when-let [filter (get-in @runtime [key :filter])] (.destroy ^Filter filter))))
                   (doFilter [_ request response chain]
                     (try
                       (let [state @runtime]
                         (if-let [session-filter (get-in state [:sessions :filter])]
                           (.doFilter ^Filter session-filter request response
                                      (reify FilterChain
                                        (doFilter [_ req res]
                                          (.doFilter ^Filter (get-in state [:security :filter]) req res chain))))
                           ;; Serve the startup page while initializing; there is a brief
                           ;; window after ready where requests skip the session filter.
                           (write-response! response (startup-response (servlet-request request response) state))))
                       (catch Exception e
                         (log/log! {:level "ERROR" :event "request_failed" :error_code (.getName (class e))})
                         (when-not (.isCommitted response)
                           (.reset response)
                           (write-response! response (error-response 500 :internal_error "Не удалось выполнить запрос."))))))))
                "/*" dispatches)
    (.addServlet context (ServletHolder. servlet) "/")
    (.setHandler server context)
    (.start server)
    (.setDaemon initialize true)
    (.start initialize)
    {:server server :datasource ds :telemetry-datasource history-ds :runtime runtime :initializer initialize}))

(defn run! [config _args]
  (let [{:keys [server datasource telemetry-datasource initializer]} (start! config)]
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. #(do (.interrupt initializer) (.stop server) (.close datasource) (.close telemetry-datasource))))
    (log/log! {:event "api_listening" :port (:port config)})
    (.join server)))
