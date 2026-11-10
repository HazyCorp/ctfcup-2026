(ns portal.db
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs])
  (:import (com.zaxxer.hikari HikariConfig HikariDataSource)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.sql Array Connection Timestamp)
           (org.postgresql.util PGobject)))

(defn datasource
  "Create a bounded JDBC pool. Connection retries happen here, not in bootstrap."
  [{:keys [database-url database-user database-password database-pool-size]
    :or {database-pool-size 8}}]
  (HikariDataSource.
   (doto (HikariConfig.)
     (.setJdbcUrl database-url)
     (.setUsername database-user)
     (.setPassword database-password)
     (.setMaximumPoolSize (int database-pool-size))
     (.setMinimumIdle 1)
     (.setConnectionTimeout 5000)
     (.setValidationTimeout 2000)
     (.setIdleTimeout 600000)
     (.setMaxLifetime 1800000)
     (.setInitializationFailTimeout -1)
     (.setConnectionInitSql "SET TIME ZONE 'UTC'")
     (.setPoolName "portal-db"))))

(defn jsonb [value]
  (doto (PGobject.) (.setType "jsonb") (.setValue (json/generate-string value))))

(defn- normalize-value [value]
  (cond
    (instance? PGobject value)
    (if (contains? #{"json" "jsonb"} (.getType ^PGobject value))
      (json/parse-string-strict (.getValue ^PGobject value) true)
      (.getValue ^PGobject value))
    (instance? Array value) (vec (.getArray ^Array value))
    (instance? Timestamp value) (.toInstant ^Timestamp value)
    :else value))

(defn- normalize-row [row]
  ;; Some code paths name the hash column sha_256 and others sha256; we normalize to sha_256 here to match the schema.
  (when row (into {} (map (fn [[k v]] [(if (= k :sha-256) :sha256 k) (normalize-value v)])) row)))

(defn execute! [connectable sql-params]
  (mapv normalize-row (jdbc/execute! connectable sql-params
                                    {:builder-fn rs/as-unqualified-kebab-maps})))

(defn execute-one! [connectable sql-params]
  (normalize-row (jdbc/execute-one! connectable sql-params
                                   {:builder-fn rs/as-unqualified-kebab-maps})))

(defn healthy? [ds]
  (try (= 1 (:ok (execute-one! ds ["SELECT 1 AS ok"])))
       (catch Exception _ false)))

(defn- checksum [s]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes ^String s StandardCharsets/UTF_8))]
    (.formatHex (java.util.HexFormat/of) digest)))

(defn migrations-current?
  ([ds] (migrations-current? ds "migrations/index.edn"))
  ([ds registry-path]
   (try
     (let [registry (edn/read-string (slurp (io/resource registry-path)))
           directory (subs registry-path 0 (inc (.lastIndexOf ^String registry-path "/")))
           applied (into {} (map (juxt :name :checksum)) (execute! ds ["SELECT name,checksum FROM schema_migrations"]))]
       (and (= (count registry) (count applied))
            (every? #(= (get applied %) (checksum (slurp (io/resource (str directory %))))) registry)))
     (catch Exception _ false))))

(defn migrate!
  "Apply the classpath registry under a database-wide advisory lock.
   A changed applied migration is skipped with a warning, never silently reapplied."
  ([ds] (migrate! ds "migrations/index.edn"))
  ([ds registry-path]
   (jdbc/with-transaction [tx ds]
    (execute! tx ["SET LOCAL lock_timeout = '60s'"])
    (execute! tx ["SELECT pg_advisory_xact_lock(734967201)"])
    (execute! tx ["CREATE TABLE IF NOT EXISTS schema_migrations (
                    name text PRIMARY KEY, checksum text NOT NULL,
                    applied_at timestamptz NOT NULL DEFAULT now())"])
    (let [registry (some-> (io/resource registry-path) slurp edn/read-string)
          directory (subs registry-path 0 (inc (.lastIndexOf ^String registry-path "/")))]
      (when-not (and (vector? registry) (seq registry)
                     (= registry (vec (sort (distinct registry)))))
        (throw (ex-info "Invalid migration registry" {:code :invalid-migrations})))
      (when-not (every? (set registry) (map :name (execute! tx ["SELECT name FROM schema_migrations"])))
        (throw (ex-info "Database contains migrations from a different schema or newer release" {:code :migration-registry-mismatch})))
      (doseq [name registry]
        (when-not (re-matches #"[0-9]{3}-[a-z0-9-]+\.sql" name)
          (throw (ex-info "Invalid migration name" {:code :invalid-migration-name})))
        (let [resource (io/resource (str directory name))
              _ (when-not resource
                  (throw (ex-info "Migration resource not found" {:migration name})))
              sql (slurp resource)
              sha (checksum sql)
              existing (execute-one! tx ["SELECT checksum FROM schema_migrations WHERE name = ?" name])]
          (if existing
            (when-not (= sha (:checksum existing))
              (throw (ex-info "Applied migration checksum mismatch" {:migration name})))
            (do
              ;; PostgreSQL accepts the whole script in one Statement call, dollar-quoted
              ;; bodies included; only scripts with functions need the semicolon split.
              (with-open [statement (.createStatement ^Connection tx)]
                (.execute statement sql))
              (execute! tx ["INSERT INTO schema_migrations(name, checksum) VALUES (?, ?)" name sha])))))
      {:migrations (count registry)}))))
