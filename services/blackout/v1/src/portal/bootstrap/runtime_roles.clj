(ns portal.bootstrap.runtime-roles
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.bootstrap.secret-views :as views]
            [portal.config :as config]
            [portal.db :as db])
  (:import (java.sql Connection)
           (org.postgresql PGConnection)))

(defn- history-user [mode]
  (config/env (str "TELEMETRY_" (str/upper-case mode) "_DATABASE_USER")
              (str "portal_history_" mode)))

(defn- role-password [cfg mode history?]
  (or (when history?
        (not-empty (System/getenv (str "TELEMETRY_" (str/upper-case mode) "_DATABASE_PASSWORD"))))
      (config/secret (:secrets-dir cfg)
                     (if history? (views/history-password mode) (views/db-password mode)))
      (throw (ex-info "Missing runtime database credential" {:mode mode :history history?}))))

(defn provision!
  "Install only the reserved logins in the bundled PostgreSQL cluster."
  [^Connection conn cfg local-history?]
  (let [^PGConnection pg (.unwrap conn PGConnection)
        logins (concat (for [mode views/db-modes] [mode false])
                       (when local-history?
                         (for [mode views/history-modes] [mode true])))]
    (jdbc/with-transaction [tx conn]
      (with-open [stmt (.createStatement ^Connection tx)]
        (doseq [[mode history?] logins]
          (let [role (str (if history? "portal_history_" "portal_") mode)
                exists (db/execute-one! tx ["SELECT 1 FROM pg_roles WHERE rolname=?" role])]
            (.execute stmt (str (if exists "ALTER ROLE " "CREATE ROLE ") role
                                " LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS"))
            (.alterUserPassword pg role (.toCharArray ^String (role-password cfg mode history?))
                                "scram-sha-256")))))))

(defn grant!
  "Replay grants after migrations, including when a provisioned runtime role is new."
  [ds history?]
  (jdbc/with-transaction [tx ds]
    (with-open [stmt (.createStatement ^Connection tx)]
      (let [file (if history? "grants/history.sql" "grants/main.sql")
            sql (slurp (io/resource file))
            ^PGConnection pg (.unwrap ^Connection tx PGConnection)]
        (.execute stmt "SET LOCAL search_path = pg_catalog, public, pg_temp")
        (.execute stmt
                  (if history?
                    (reduce (fn [script mode]
                              (str/replace script (str "@" mode "@")
                                           (.escapeIdentifier pg (history-user mode))))
                            sql views/history-modes)
                    sql))))))
