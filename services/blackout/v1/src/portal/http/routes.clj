(ns portal.http.routes
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [reitit.ring :as ring]
            [ring.util.response :as response]
            [portal.auth :as auth]
            [portal.health :as health]
            [portal.http.codec :refer [error-response]]
            [portal.logging :as log]))

(defn- optional-routes
  [ds config]
  (mapcat (fn [[resource symbol]]
            (if (io/resource resource) ((requiring-resolve symbol) ds config) []))
   [["portal/auth/integrations.clj" 'portal.auth.integrations/routes]
    ["portal/observability.clj" 'portal.observability/routes]
    ["portal/auth/management.clj" 'portal.auth.management/routes]
    ["portal/domain.clj" 'portal.domain/routes]
    ["portal/messaging/service.clj" 'portal.messaging.service/routes]
    ["portal/files/service.clj" 'portal.files.service/routes]]))

(defn handler
  [ds config]
  (let
    [router (ring/router
             (into (vec (auth/routes ds config))
                   (concat
                    [["/oidc/callback"
                      {:get (fn [_] {:status 303 :headers {"Location" "/" "Cache-Control" "no-store"
                                                           "Referrer-Policy" "no-referrer"}})}]
                     ["/health/live" {:get (fn [_] {:status 200 :body {:status "alive"}})}]
                     ["/health/ready" {:get (fn [_] (health/check ds config))}]
                     ["/api/diagnostics"
                      {:get (fn [request] (auth/require-user! request) (health/check ds config))}]]
                    (optional-routes ds config))))
     fallback
     (fn [request]
       (if (str/starts-with? (:uri request) "/api/")
         (error-response 404 :not_found "Ресурс не найден.")
         (or
          (response/resource-response (subs (:uri request) 1) {:root "public"})
          (some-> (response/resource-response "index.html" {:root "public"})
                  (response/content-type "text/html; charset=utf-8"))
          {:status 503
           :headers {"Content-Type" "text/html; charset=utf-8"}
           :body
           "<!doctype html><html lang=ru><meta charset=utf-8><title>Диспетчерская</title><h1>Диспетчерская</h1><p>Интерфейс собирается. Проверка готовности: /health/ready</p></html>"})))
     dispatch (ring/ring-handler router fallback)]
    (fn [request]
      (try (let [identity (or (:identity request) (auth/identity-from-context ds))
                 request (assoc request :identity identity)
                 mutation? (contains? #{:post :put :patch :delete} (:request-method request))
                 origin (get-in request [:headers "origin"])]
             (when (and mutation? origin (not= (:public-base-url config) origin))
               (auth/failure 403 :invalid_origin "Источник запроса не разрешён."))
             (when (and (:must-change-password identity)
                        (str/starts-with? (:uri request) "/api/")
                        (not (contains? #{"/api/me" "/api/auth/csrf" "/api/auth/password"
                                          "/api/auth/logout" "/api/sessions"}
                                        (:uri request))))
               (auth/failure 403
                             :password_change_required
                             "Необходимо сменить первоначальный пароль."))
             (dispatch request))
           (catch clojure.lang.ExceptionInfo e
             (let [{:keys [status code message]} (ex-data e)]
               (error-response (or status 400)
                               (or code :invalid_request)
                               (or message (.getMessage e)))))
           (catch org.postgresql.util.PSQLException e
             (if (= "23505" (.getSQLState e))
               (error-response 409
                               :conflict
                               "Запись уже существует или была изменена другим пользователем.")
               (do (binding [*out* *err*]
                     (log/log! {:level "ERROR" :event "sql_error" :error_code (.getSQLState e)}))
                   (error-response 503
                                   :database_unavailable
                                   "Не удалось сохранить данные. Повторите запрос."))))
           (catch Exception e
             (binding [*out* *err*]
               (log/log! {:level "ERROR" :event "request_failed" :error_code (.getName (class e))}))
             (error-response 500 :internal_error "Не удалось выполнить запрос."))))))
