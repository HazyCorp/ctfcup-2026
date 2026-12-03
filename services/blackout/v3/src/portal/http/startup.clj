(ns portal.http.startup
  (:require [clojure.string :as str]
            [ring.middleware.params :refer [wrap-params]]
            [ring.middleware.content-type :refer [wrap-content-type]]
            [portal.auth.security :as security]
            [portal.db :as db]
            [portal.health :as health]
            [portal.http.codec :refer [error-response]]
            [portal.http.routes :refer [handler]]
            [portal.logging :as log])
  (:import [jakarta.servlet Filter]))

(def startup-labels
  [[:postgres "База приложения и миграции"] [:telemetry-history "История телеметрии и миграции"]
   [:seed "Демонстрационные данные и OIDC-клиент"] [:bootstrap "Подготовка хранилища и очередей"]
   [:garage "Хранилище вложений"] [:nats "Очереди событий"]
   [:temporal-worker "Обработчик длительных процессов"]])

(defn startup-response
  [request state]
  (let [phase (:phase state)
        checks (:checks state)]
    (case (:uri request)
      "/health/live" {:status 200 :body {:status "alive" :phase phase}}
      "/health/ready" {:status 503
                       :body {:status (if (= phase "failed") "failed" "starting")
                              :phase phase
                              :dependencies checks}}
      (if (str/starts-with? (:uri request) "/api/")
        (error-response 503
                        :starting
                        "Портал запускается. Повторите запрос через несколько секунд.")
        {:status 503
         :headers
         {"Content-Type" "text/html; charset=utf-8" "Retry-After" "3" "Cache-Control" "no-store"}
         :body
         (str
          "<!doctype html><html lang=ru><meta charset=utf-8><meta name=viewport content='width=device-width, initial-scale=1'><meta http-equiv=refresh content=3>"
          "<title>Запуск диспетчерской</title><style>body{font:18px system-ui;background:#edf2ef;color:#16342d;margin:8vh auto;padding:24px;max-width:680px}h1{font-size:32px}p{line-height:1.6}ul{padding:0;list-style:none}li{display:flex;justify-content:space-between;gap:18px;border-bottom:1px solid #ccd8d2;padding:10px 0}span{white-space:nowrap;font-size:15px}</style>"
          "<h1>Диспетчерская запускается</h1><p>Подготавливаем данные, хранилище файлов и обработчики процессов. Страница обновится автоматически.</p><ul>"
          (apply str
                 (for [[key label] startup-labels]
                   (str "<li>"
                        label
                        "<span>"
                        (if (= "ready" (get checks key)) "Готово" "Ожидание")
                        "</span></li>")))
          "</ul>"
          (when (= phase "security") "<p>Подключаем защищённый кабинет и серверные сессии.</p>")
          (when (= phase "failed")
            "<p>Инициализация не завершилась за отведённое время. Проверьте состояние контейнеров bootstrap и перезапустите API после устранения причины.</p>")
          "</html>")}))))

(defn- startup-checks
  [ds history-ds config]
  (let [app-schema? (db/migrations-current? ds)
        history-schema? (db/migrations-current? history-ds "history-migrations/index.edn")
        seed? (and app-schema?
                   (try (boolean (db/execute-one!
                                  ds
                                  ["SELECT phase FROM bootstrap_state WHERE phase='seed-ready'"]))
                        (catch Exception _ false)))
        prerequisites? (and app-schema? history-schema? seed?)
        dependencies (when prerequisites?
                       (health/refresh! ds config)
                       (health/check ds config))
        checks (merge (zipmap (map first startup-labels) (repeat "waiting"))
                      {:postgres (if app-schema? "ready" "waiting")
                       :telemetry-history (if history-schema? "ready" "waiting")
                       :seed (if seed? "ready" "waiting")}
                      (get-in dependencies [:body :dependencies]))]
    {:ready? (and prerequisites? (= 200 (:status dependencies))) :checks checks}))

(defn initialize-runtime!
  [ds history-ds config runtime filter-config]
  (let [deadline (+ (System/currentTimeMillis)
                    (long (or (:startup-timeout-ms config)
                              (* 1000
                                 (Long/parseLong (or (System/getenv "STARTUP_TIMEOUT_SECONDS")
                                                     "900"))))))]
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
                  (reset! runtime
                    {:phase "ready" :checks checks :security security :sessions sessions :app app})
                  (log/log! {:event "portal_ready" :port (:port config)})
                  true)
                (catch Exception e
                  (swap! runtime assoc :error-code (.getName (class e)))
                  (log/log! {:level "ERROR"
                             :event "runtime_initialization_retry"
                             :error_code (.getName (class e))})
                  false)))]
        (cond
          (:closed? @(:readiness config)) nil
          initialized?
          (while (not (:closed? @(:readiness config)))
            (Thread/sleep health/refresh-ms)
            (health/refresh! ds config))
          (< (System/currentTimeMillis) deadline)
          (do (Thread/sleep 1000) (recur))
          :else
          (do (swap! runtime assoc :phase "failed" :error-code "startup_timeout")
              (log/log! {:level "ERROR"
                         :event "runtime_initialization_timeout"
                         :error_code "startup_timeout"})))))))
