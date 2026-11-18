(ns portal.db
  (:require [portal.json :as json]
            [camel-snake-kebab.core :as csk]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs])
  (:import (com.zaxxer.hikari HikariConfig HikariDataSource)
           (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.sql Array Connection ResultSet Timestamp)
           (org.postgresql.util PGobject)))

(defn datasource
  "Create a bounded JDBC pool. Connection retries happen here, not in bootstrap."
  [{:keys [database-url database-user database-password database-pool-size]
    :or {database-pool-size 8}}]
  (HikariDataSource. (doto (HikariConfig.)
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
                       ;; The portal has more SQL shapes than pgjdbc's default
                       ;; cache. Reuse parsed/prepared statements across requests.
                       (.addDataSourceProperty "prepareThreshold" "1")
                       (.addDataSourceProperty "preparedStatementCacheQueries" "1024")
                       (.addDataSourceProperty "preparedStatementCacheSizeMiB" "16")
                       (.setPoolName "portal-db"))))

(defn jsonb [value] (doto (PGobject.) (.setType "jsonb") (.setValue (json/generate-string value))))

(defn- normalize-value
  [value]
  (cond (instance? PGobject value) (if (contains? #{"json" "jsonb"} (.getType ^PGobject value))
                                     (json/parse-string-strict (.getValue ^PGobject value) true)
                                     (.getValue ^PGobject value))
        (instance? Array value) (vec (.getArray ^Array value))
        (instance? Timestamp value) (.toInstant ^Timestamp value)
        :else value))

(def ^:private result-options
  ;; Labels come from the fixed application SQL, never request data. Avoid
  ;; rebuilding regex-based name conversions for every column of every query.
  {:builder-fn (rs/builder-adapter rs/as-unqualified-modified-maps
                 (fn [_ ^ResultSet result ^Integer column]
                   (let [value (.getObject result column)]
                     (if (and (instance? PGobject value)
                              (= "parameters" (.getColumnLabel (.getMetaData result) column)))
                       (json/parse-parameters-json (.getValue ^PGobject value))
                       (normalize-value value)))))
   :label-fn (memoize (fn [label]
                        (let [label (csk/->kebab-case label)]
                          (if (= "sha-256" label) "sha256" label))))})

(def ^:dynamic *write-batch* nil)

(defn- pending-writes! [connectable]
  (when (and *write-batch* (identical? connectable (:connection *write-batch*)))
    (let [pending (:statements *write-batch*)]
      (first (swap-vals! pending (constantly []))))))

(defn- execute-results! [connectable statements]
  (let [sql (into [(str/join ";" (map first statements))] (mapcat rest statements))]
    (jdbc/execute! connectable sql (assoc result-options :multi-rs true))))

(defn flush-writes! [connectable]
  (when-let [pending (seq (pending-writes! connectable))]
    (execute-results! connectable pending))
  nil)

(defmacro with-transaction
  "Batch explicitly deferred writes until the next read or commit. Statements
   retain their order and transaction; failed bodies never flush or commit."
  [[binding connectable & [options]] & body]
  `(jdbc/with-transaction [~binding ~connectable ~@(when options [options])]
     (if (and *write-batch* (identical? ~binding (:connection *write-batch*)))
       (do ~@body)
       (binding [*write-batch* {:connection ~binding :statements (atom [])}]
         (let [result# (do ~@body)]
           (flush-writes! ~binding)
           result#)))))

(defn write!
  "Enqueue a statement whose result is deliberately unused. Outside an opted-in
   transaction execute immediately. Do not use around external JDBC consumers."
  [connectable sql-params]
  (if (and *write-batch* (identical? connectable (:connection *write-batch*)))
    (swap! (:statements *write-batch*) conj sql-params)
    (jdbc/execute! connectable sql-params result-options))
  nil)

(defn execute!
  [connectable sql-params]
  (if-let [pending (seq (pending-writes! connectable))]
    (peek (execute-results! connectable (conj (vec pending) sql-params)))
    (jdbc/execute! connectable sql-params result-options)))

(defn execute-one!
  [connectable sql-params]
  (if-let [pending (seq (pending-writes! connectable))]
    (first (peek (execute-results! connectable (conj (vec pending) sql-params))))
    (jdbc/execute-one! connectable sql-params result-options)))

(defn domain-one!
  "Translate only structured domain failures from trusted database functions.
   SQL constraints, connection failures and unstructured errors keep their type."
  [connectable sql-params]
  (try (execute-one! connectable sql-params)
       (catch org.postgresql.util.PSQLException e
         (let [detail (when (= "P0001" (.getSQLState e))
                        (some-> e .getServerErrorMessage .getDetail))
               error (when detail
                       (try (json/parse-string-strict detail true)
                            (catch Exception _ nil)))]
           (if (and (true? (:portal_domain_error error))
                    (integer? (:status error)) (<= 400 (:status error) 499)
                    (string? (:code error)) (string? (:message error)))
             (throw (ex-info (:message error)
                            {:status (:status error) :code (keyword (:code error))
                             :message (:message error)} e))
             (throw e))))))

(defn execute-many!
  "Send independent parameterized statements in one JDBC exchange; keep typed result sets.
   Mutating callers must already own a transaction. SQL comes only from application code."
  [connectable statements]
  (if (seq statements)
    (let [pending (pending-writes! connectable)]
      (subvec (execute-results! connectable (into (vec pending) statements)) (count pending)))
    []))

(defn healthy?
  [ds]
  (try (= 1 (:ok (execute-one! ds ["SELECT 1 AS ok"]))) (catch Exception _ false)))

(defn- checksum
  [s]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes ^String s StandardCharsets/UTF_8))]
    (.formatHex (java.util.HexFormat/of) digest)))

(defn migrations-current?
  ([ds] (migrations-current? ds "migrations/index.edn"))
  ([ds registry-path]
   (try (let [registry (edn/read-string (slurp (io/resource registry-path)))
              directory (subs registry-path 0 (inc (.lastIndexOf ^String registry-path "/")))
              applied (into {}
                            (map (juxt :name :checksum))
                            (execute! ds ["SELECT name,checksum FROM schema_migrations"]))]
          (and (= (count registry) (count applied))
               (every? #(= (get applied %) (checksum (slurp (io/resource (str directory %)))))
                       registry)))
        (catch Exception _ false))))

(defn migrate!
  "Apply the classpath registry under a database-wide advisory lock.
   A changed applied migration is skipped with a warning, never silently reapplied."
  ([ds] (migrate! ds "migrations/index.edn"))
  ([ds registry-path]
   (jdbc/with-transaction [tx ds]
     (execute! tx ["SET LOCAL lock_timeout = '60s'"])
     (execute! tx ["SELECT pg_advisory_xact_lock(734967201)"])
     (execute!
      tx
      ["CREATE TABLE IF NOT EXISTS schema_migrations (
                    name text PRIMARY KEY, checksum text NOT NULL,
                    applied_at timestamptz NOT NULL DEFAULT now())"])
     (let [registry (some-> (io/resource registry-path)
                            slurp
                            edn/read-string)
           directory (subs registry-path 0 (inc (.lastIndexOf ^String registry-path "/")))]
       (when-not (and (vector? registry)
                      (seq registry)
                      (= registry (vec (sort (distinct registry)))))
         (throw (ex-info "Invalid migration registry" {:code :invalid-migrations})))
       (when-not (every? (set registry)
                         (map :name (execute! tx ["SELECT name FROM schema_migrations"])))
         (throw (ex-info "Database contains migrations from a different schema or newer release"
                         {:code :migration-registry-mismatch})))
       (doseq [name registry]
         (when-not (re-matches #"[0-9]{3}-[a-z0-9-]+\.sql" name)
           (throw (ex-info "Invalid migration name" {:code :invalid-migration-name})))
         (let [resource (io/resource (str directory name))
               _ (when-not resource
                   (throw (ex-info "Migration resource not found" {:migration name})))
               sql (slurp resource)
               sha (checksum sql)
               existing
               (execute-one! tx ["SELECT checksum FROM schema_migrations WHERE name = ?" name])]
           (if existing
             (when-not (= sha (:checksum existing))
               (throw (ex-info "Applied migration checksum mismatch" {:migration name})))
             (do
               ;; PostgreSQL accepts the whole script in one Statement call, dollar-quoted
               ;; bodies included; only scripts with functions need the semicolon split.
               (with-open [statement (.createStatement ^Connection tx)] (.execute statement sql))
               (execute! tx
                         ["INSERT INTO schema_migrations(name, checksum) VALUES (?, ?)" name
                          sha])))))
       {:migrations (count registry)}))))
