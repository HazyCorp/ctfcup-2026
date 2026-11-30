(ns portal.config
  (:require [clojure.string :as str]
            [clojure.java.io :as io]))

(defn env [key default] (or (not-empty (System/getenv key)) default))

(defn secret [dir name] (let [f (io/file dir name)] (when (.exists f) (str/trim (slurp f)))))

(defn telemetry-retention
  [cfg]
  (let [configured (:telemetry-retention cfg)
        days (fn [key default]
               (let [value (try (Integer/parseInt (str (get configured key default)))
                                (catch Exception _ nil))]
                 (when-not (and value (<= 1 value 3650))
                   (throw (ex-info
                           "Telemetry retention must contain integer days from 1 through 3650"
                           {:code :invalid-telemetry-retention :field key})))
                 value))
        raw (days :raw-days 7)
        minute (days :minute-days 90)
        hour (days :hour-days 365)]
    (when-not (<= raw minute hour)
      (throw (ex-info "Telemetry retention must satisfy raw <= minute <= hour"
                      {:code :invalid-telemetry-retention})))
    ;; The stream can deliver for seven days before a failure is retained for
    ;; thirty more. A raw partition also lives through its entire UTC day.
    {:raw-days raw :minute-days minute :hour-days hour :dedup-days (max 38 (inc raw) hour)}))

(defn load-config
  []
  (let [dir (env "SECRETS_DIR" "/run/portal-secrets")
        base (str/replace (env "PUBLIC_BASE_URL" "http://localhost:8080") #"/$" "")]
    {:secrets-dir dir
     :oidc-secrets-dir (env "OIDC_SECRETS_DIR" dir)
     :demo-secrets-dir (env "DEMO_SECRETS_DIR" (io/file dir "operator"))
     :public-base-url base
     :port (Integer/parseInt (env "PORT" "8080"))
     :database-url (env "DATABASE_URL" "jdbc:postgresql://postgres:5432/portal")
     :database-user (env "DATABASE_USER" "portal")
     :database-pool-size (Integer/parseInt (env "DATABASE_POOL_SIZE" "8"))
     :database-password (or (System/getenv "DATABASE_PASSWORD") (secret dir "database-password"))
     :telemetry-database-url (env "TELEMETRY_DATABASE_URL"
                                  "jdbc:postgresql://postgres:5432/portal_history")
     :telemetry-database-user (env "TELEMETRY_DATABASE_USER" "portal_history")
     :telemetry-database-password (or (not-empty (System/getenv "TELEMETRY_DATABASE_PASSWORD"))
                                      (secret dir "telemetry-database-password"))
     :telemetry-retention (telemetry-retention
                           {:telemetry-retention
                            {:raw-days (env "TELEMETRY_RAW_RETENTION_DAYS" "7")
                             :minute-days (env "TELEMETRY_MINUTE_RETENTION_DAYS" "90")
                             :hour-days (env "TELEMETRY_HOUR_RETENTION_DAYS" "365")}})
     :secure-cookies (str/starts-with? base "https://")
     :session-timeout-seconds 28800
     :nats-url (env "NATS_URL" "nats://nats:4222")
     :temporal-address (env "TEMPORAL_ADDRESS" "temporal:7233")
     :temporal-namespace (env "TEMPORAL_NAMESPACE" "portal")
     :temporal-task-queue (env "TEMPORAL_TASK_QUEUE" "portal-processes")
     :s3-endpoint (env "S3_ENDPOINT" "http://garage:3900")}))
