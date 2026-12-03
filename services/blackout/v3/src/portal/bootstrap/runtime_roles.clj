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

(defn- default-name [mode history?]
  (str (if history? "portal_history_" "portal_") mode))

(defn- marker [mode] (str "Blackout bundled historian " mode))

(defn- role-state [tx role]
  (db/execute-one! tx
    ["SELECT shobj_description(r.oid, 'pg_authid') AS marker,
             rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls AS elevated,
             EXISTS (SELECT FROM pg_auth_members WHERE member=r.oid OR roleid=r.oid) AS membership,
             EXISTS (SELECT FROM pg_shdepend WHERE refclassid='pg_authid'::regclass
                       AND refobjid=r.oid AND deptype='o') AS owns
        FROM pg_roles r WHERE rolname=?" role]))

(defn- validate-existing! [role {:keys [elevated membership owns]}]
  (when (or elevated membership owns)
    (throw (ex-info "Bundled runtime login has privileged attributes, role membership or ownership; review the restored role"
                    {:code :unexpected-runtime-role :role role}))))

(defn- custom-history? [mode role existing]
  (let [custom? (not= role (default-name mode true))
        reserved (concat (map #(default-name % false) views/db-modes)
                         (map #(default-name % true) views/history-modes))]
    (when (and custom? (or (some #{role} reserved)
                           (and existing (not= (marker mode) (:marker existing)))))
      (throw (ex-info "Custom bundled historian name belongs to another role; choose an unused name"
                      {:code :runtime-role-name-in-use :role role})))
    custom?))

(defn provision!
  "Provision the bundled runtime logins. An existing custom name must belong to this service."
  [^Connection conn cfg local-history?]
  (let [^PGConnection pg (.unwrap conn PGConnection)
        logins (concat (for [mode views/db-modes] [mode false])
                       (when local-history? (for [mode views/history-modes] [mode true])))
        names (mapv (fn [[mode h]] (if h (history-user mode) (default-name mode false))) logins)
        owners (set (remove nil? [(:database-user cfg) (when local-history? (:telemetry-database-user cfg))
                                 "postgres" "portal_temporal"]))]
    (when (or (not= (count names) (count (set names)))
              (some #(or (owners %) (str/starts-with? % "pg_")
                         (str/blank? %) (> (alength (.getBytes ^String % "UTF-8")) 63)) names))
      (throw (ex-info "Bundled runtime logins require distinct non-owner role names"
                      {:code :invalid-runtime-role})))
    (jdbc/with-transaction [tx conn]
      (with-open [stmt (.createStatement ^Connection tx)]
        (doseq [[[mode history?] role] (map vector logins names)]
          (let [identifier (.escapeIdentifier pg role)
                existing (role-state tx role)
                custom? (and history? (custom-history? mode role existing))]
            (when existing (validate-existing! role existing))
            (.execute stmt (str (if existing "ALTER ROLE " "CREATE ROLE ") identifier " LOGIN"))
            (when (and custom? (nil? existing))
              (.execute stmt (str "COMMENT ON ROLE " identifier " IS '" (marker mode) "'")))
            (.alterUserPassword pg role (.toCharArray ^String (role-password cfg mode history?))
                                "scram-sha-256")))))))

(defn- managed-names [tx local-history?]
  (let [defaults (concat (map #(default-name % false) views/db-modes)
                         (when local-history? (map #(default-name % true) views/history-modes)))]
    (mapv :rolname
          (db/execute! tx
            (into [(str "SELECT rolname FROM pg_roles WHERE rolname IN ("
                        (str/join "," (repeat (count defaults) "?"))
                        ") OR shobj_description(oid,'pg_authid') IN (?,?) ORDER BY rolname")]
                  (concat defaults (map marker views/history-modes)))))))

(defn- reset-grants! [tx stmt ^PGConnection pg local-history?]
  (let [names (managed-names tx local-history?)]
    (when (seq names)
      (doseq [role names] (validate-existing! role (role-state tx role)))
      (let [roles (str/join ", " (map #(.escapeIdentifier pg %) names))
            database (:name (db/execute-one! tx ["SELECT current_database() AS name"]))]
        (doseq [kind ["TABLES" "SEQUENCES" "ROUTINES"]]
          (.execute stmt (str "REVOKE ALL PRIVILEGES ON ALL " kind " IN SCHEMA public FROM " roles))
          (doseq [scope ["" " IN SCHEMA public"]]
            (.execute stmt (str "ALTER DEFAULT PRIVILEGES" scope " REVOKE ALL ON " kind " FROM " roles))))
        (.execute stmt (str "REVOKE CREATE ON DATABASE " (.escapeIdentifier pg database) " FROM " roles))
        (.execute stmt (str "REVOKE ALL ON SCHEMA public FROM " roles))))))

(defn grant!
  "Restore service-owned privileges to the manifest. External historian logins are managed by its operator."
  [ds history? local-history?]
  (jdbc/with-transaction [tx ds]
    (with-open [stmt (.createStatement ^Connection tx)]
      (let [file (if history? "grants/history.sql" "grants/main.sql")
            sql (slurp (io/resource file))
            ^PGConnection pg (.unwrap ^Connection tx PGConnection)]
        (.execute stmt "SET LOCAL search_path = pg_catalog, public, pg_temp")
        (when (and history? local-history?)
          (doseq [mode views/history-modes
                  :let [role (history-user mode) existing (role-state tx role)]]
            (when-not existing
              (throw (ex-info "Bundled historian login must be provisioned before migration"
                              {:code :missing-runtime-role :role role})))
            (custom-history? mode role existing)))
        (when (or (not history?) local-history?) (reset-grants! tx stmt pg local-history?))
        (.execute stmt (if history?
                         (str/replace sql #"@(api|ingest)@"
                                      (fn [[_ mode]] (.escapeIdentifier pg (history-user mode))))
                         sql))))))
