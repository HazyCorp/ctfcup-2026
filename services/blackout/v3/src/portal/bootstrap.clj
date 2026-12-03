(ns portal.bootstrap
  "Ordered and idempotent installation phases. Credentials are written to files and never printed to the console."
  (:refer-clojure :exclude [run!])
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.bootstrap.secret-views :as views]
            [portal.bootstrap.infrastructure :as infra]
            [portal.bootstrap.runtime-roles :as roles])
  (:import (com.nimbusds.jose.jwk.gen RSAKeyGenerator)
           (java.nio.channels FileChannel)
           (java.nio.file Files StandardOpenOption StandardCopyOption)
           (java.nio.file.attribute PosixFilePermissions)
           (java.security SecureRandom)
           (java.sql DriverManager)
           (java.util Base64 UUID)))

(defn- event!
  [phase status]
  (println (str "{\"service\":\"bootstrap\",\"event\":\"" phase "\",\"status\":\"" status "\"}")))

(defn- random-secret
  []
  (let [bytes (byte-array 32)]
    (.nextBytes (SecureRandom.) bytes)
    (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) bytes)))

(defn- ensure-file!
  [directory filename generate]
  (let [file (io/file directory filename)]
    (when-not (.exists file)
      ;; Persist to a temp file, fsync, then rename over the target. If the rename is
      ;; interrupted, boot regenerates the key on the next run.
      (let [temporary (Files/createTempFile (.toPath (io/file directory))
                                            ".secret-"
                                            ".tmp"
                                            (into-array java.nio.file.attribute.FileAttribute
                                                        [(PosixFilePermissions/asFileAttribute
                                                          (PosixFilePermissions/fromString
                                                           "rw-------"))]))]
        (try (Files/write temporary
                          (.getBytes (str (generate) "\n") "UTF-8")
                          (into-array StandardOpenOption
                                      [StandardOpenOption/WRITE
                                       StandardOpenOption/TRUNCATE_EXISTING]))
             (with-open [channel (FileChannel/open temporary
                                                   (into-array StandardOpenOption
                                                               [StandardOpenOption/WRITE]))]
               (.force channel true))
             (Files/move temporary
                         (.toPath file)
                         (into-array StandardCopyOption [StandardCopyOption/ATOMIC_MOVE]))
             (finally (Files/deleteIfExists temporary)))))
    file))

(defn- directory-lock
  [directory f]
  (.mkdirs (io/file directory))
  (with-open [channel (FileChannel/open (.toPath (io/file directory ".bootstrap.lock"))
                                        (into-array StandardOpenOption
                                                    [StandardOpenOption/CREATE
                                                     StandardOpenOption/WRITE]))]
    (let [deadline (+ (System/currentTimeMillis) 120000)]
      (loop []
        (if-let [lock (try (.tryLock channel)
                           (catch java.nio.channels.OverlappingFileLockException _ nil))]
          (try (f) (finally (.release lock)))
          (if (< (System/currentTimeMillis) deadline)
            (do (Thread/sleep 200) (recur))
            (throw (ex-info "Bootstrap lock timeout" {:code :bootstrap-timeout}))))))))

(defn secrets!
  [config]
  (let [directory (:secrets-dir config)
        signing-dir (or (:oidc-secrets-dir config) directory)
        pg-directory (or (:postgres-secrets-dir config)
                         (System/getenv "POSTGRES_SECRETS_DIR")
                         "/run/postgres-secrets")]
    (directory-lock
     directory
     (fn []
       (views/import-file! directory pg-directory "postgres-password" ensure-file!)
       (doseq [name ["garage.toml" "garage-rpc-secret" "garage-admin-token" "temporal-password"
                     "grafana-password" "nats-bootstrap-password"]]
         (views/import-file! directory (infra/infra-dir config) name ensure-file!))
       (doseq [name (concat ["postgres-password" "database-password" "telemetry-database-password"]
                            (map views/db-password views/db-modes)
                            (map views/history-password views/history-modes))]
         (ensure-file! directory name random-secret))
       (views/signing-dir! directory signing-dir
                           #(.toJSONString (.generate (.keyID (RSAKeyGenerator. 2048)
                                                               (str (UUID/randomUUID)))))
                           ensure-file!)
       (infra/prepare-secrets! (assoc config :infra-secrets-dir directory) ensure-file!)
       (views/write! directory)))
    (event! "secrets" "ready")))

(defn- read-secret [directory filename] (str/trim (slurp (io/file directory filename))))

(defn- retry-bounded
  [description f]
  (let [deadline (+ (System/currentTimeMillis) 120000)]
    (loop []
      (let [result (try {:value (f)} (catch Exception e {:error e}))]
        (if-let [error (:error result)]
          (if (< (System/currentTimeMillis) deadline)
            (do (Thread/sleep 1000) (recur))
            (throw (ex-info (str description " unavailable after 120s")
                            {:code :bootstrap-dependency-timeout}
                            error)))
          (:value result))))))

(defn- quoted-identifier
  [s]
  (when-not (re-matches #"[a-z][a-z0-9_]{0,62}" s)
    (throw (ex-info "Unsafe database identifier" {:code :invalid-database-identifier})))
  (str "\"" s "\""))

(defn- bundled-historian? [config]
  (let [endpoint (fn [url]
                   (let [props (org.postgresql.Driver/parseURL url nil)]
                     (mapv #(.getProperty props %) ["PGHOST" "PGPORT"])))
        admin-url (or (System/getenv "POSTGRES_ADMIN_URL") "jdbc:postgresql://postgres:5432/postgres")]
    (= (endpoint admin-url) (endpoint (:telemetry-database-url config)))))

(defn migrate!
  [config]
  (with-open [ds (db/datasource config)]
    (retry-bounded "Application database" #(db/execute-one! ds ["SELECT 1"]))
    (db/migrate! ds)
    (with-open [history-ds ((requiring-resolve 'portal.telemetry.store/datasource) config)]
      (retry-bounded "Telemetry history database" #(db/execute-one! history-ds ["SELECT 1"]))
      ((requiring-resolve 'portal.telemetry.store/migrate-history!) history-ds)
      ((requiring-resolve 'portal.telemetry.store/migrate-legacy-history!) ds history-ds config)
      (when (.isFile (io/file (:secrets-dir config) "runtime-api-db-password"))
        (let [local-history? (bundled-historian? config)]
          (roles/grant! ds false local-history?)
          (roles/grant! history-ds true local-history?)))))
  (event! "migrate" "ready"))

(defn database!
  [config]
  (let [admin-url (or (System/getenv "POSTGRES_ADMIN_URL")
                      "jdbc:postgresql://postgres:5432/postgres")
        pg-directory (or (:postgres-secrets-dir config)
                         (System/getenv "POSTGRES_SECRETS_DIR")
                         "/run/postgres-secrets")
        admin-password (read-secret pg-directory "postgres-password")
        local-history? (bundled-historian? config)
        app-user (:database-user config)
        app-password (read-secret (:secrets-dir config) "database-password")
        app-db (or (System/getenv "POSTGRES_APP_DB") "portal")]
    (with-open [connection (retry-bounded
                            "PostgreSQL"
                            #(DriverManager/getConnection admin-url "postgres" admin-password))]
      (with-open [statement (.createStatement connection)]
        (.execute statement "SELECT pg_advisory_lock(27102701)")
        (try
          (when-not (db/execute-one! connection
                                     ["SELECT 1 FROM pg_roles WHERE rolname = ?" app-user])
            ;; The generated password is base64url, so a quote is impossible; we still escape
            ;; in case the env var was overridden by hand.
            (.execute statement
                      (str "CREATE ROLE "
                           (quoted-identifier app-user)
                           " LOGIN PASSWORD '"
                           (str/replace app-password "'" "''")
                           "'")))
          (when-not (db/execute-one! connection
                                     ["SELECT 1 FROM pg_database WHERE datname = ?" app-db])
            (.execute statement
                      (str "CREATE DATABASE " (quoted-identifier app-db)
                           " OWNER " (quoted-identifier app-user))))
          (when local-history?
            (let [history-user (:telemetry-database-user config)
                  history-password (:telemetry-database-password config)]
              (when-not (db/execute-one! connection
                                         ["SELECT 1 FROM pg_roles WHERE rolname=?" history-user])
                (.execute statement
                          (str "CREATE ROLE "
                               (quoted-identifier history-user)
                               " LOGIN PASSWORD '"
                               (str/replace history-password "'" "''")
                               "'")))
              (when-not (db/execute-one! connection
                                         ["SELECT 1 FROM pg_database WHERE datname='portal_history'"])
                (.execute statement
                          (str "CREATE DATABASE portal_history OWNER "
                               (quoted-identifier history-user))))))
          (let [temporal-password
                (read-secret ((requiring-resolve 'portal.bootstrap.infrastructure/infra-dir) config)
                             "temporal-password")]
            (when-not (db/execute-one! connection
                                       ["SELECT 1 FROM pg_roles WHERE rolname='portal_temporal'"])
              (.execute statement
                        (str "CREATE ROLE portal_temporal LOGIN PASSWORD '" temporal-password "'")))
            (doseq [name ["temporal" "temporal_visibility"]]
              (when-not (db/execute-one! connection
                                         ["SELECT 1 FROM pg_database WHERE datname=?" name])
                (.execute
                 statement
                 (str "CREATE DATABASE " (quoted-identifier name) " OWNER portal_temporal")))))
          (roles/provision! connection config local-history?)
          (finally (.execute statement "SELECT pg_advisory_unlock(27102701)")))))
    (migrate! (assoc config :database-password app-password))
    (event! "database" "ready")))

(defn seed!
  [config]
  (with-open [ds (db/datasource config)]
    (let [directory (or (:demo-secrets-dir config) (io/file (:secrets-dir config) "operator"))
          hash-password (requiring-resolve 'portal.auth/hash-password)
          seed-demo (requiring-resolve 'portal.organizations.service/seed-demo!)]
      (seed-demo ds
                 {:email "admin@demo.local"
                  :name "Администратор демонстрационной организации"
                  :organization-name "Северные электрические сети"
                  :district-name "Центральный район"
                  ;; Called under the seed transaction lock only for a new demo identity.
                  :password-hash-fn #(hash-password
                                      (str/trim (slurp (ensure-file! directory
                                                                     "demo-initial-password"
                                                                     random-secret))))})
      ((requiring-resolve 'portal.auth/ensure-test-client!) ds config)
      (when (io/resource "portal/domain.clj") ((requiring-resolve 'portal.domain/seed-demo!) ds))
      (db/execute!
       ds
       ["INSERT INTO bootstrap_state(phase) VALUES ('seed-ready') ON CONFLICT(phase) DO UPDATE SET completed_at=now()"])
      (event! "seed" "ready"))))

(defn infrastructure!
  [config]
  (with-open [ds (db/datasource config)]
    (jdbc/with-transaction [tx ds]
      (db/execute! tx ["SELECT pg_advisory_xact_lock(27102702)"])
      (let [initialized (db/execute-one! tx ["SELECT phase FROM bootstrap_state WHERE phase='infrastructure-ready'"])]
        (retry-bounded "Garage" #(infra/garage! (assoc config :first-storage-bootstrap? (nil? initialized)))))
      (retry-bounded "NATS" #((requiring-resolve 'portal.messaging.nats/bootstrap!) config))
      (retry-bounded "Storage roundtrip" #((requiring-resolve 'portal.files.service/probe!) config))
      (db/execute!
       tx
       ["INSERT INTO bootstrap_state(phase) VALUES ('infrastructure-ready') ON CONFLICT(phase) DO NOTHING"])))
  (event! "infrastructure" "ready"))

(defn run!
  [config args]
  (case (or (first args) "all")
    "secrets" (secrets! config)
    "database" (database! config)
    "migrate" (migrate! config)
    "seed" (seed! config)
    "infrastructure" (infrastructure! config)
    "temporal" (do (retry-bounded "Temporal"
                                  #((requiring-resolve 'portal.workflows.client/ensure-namespace!)
                                     config))
                   (event! "temporal" "ready"))
    "rotate-oidc" ((requiring-resolve 'portal.auth.keys/rotate!) config)
    "all"
    (do (secrets! config)
        (let [config (assoc config
                            :infra-secrets-dir (:secrets-dir config)
                            :postgres-secrets-dir (:secrets-dir config)
                            :database-password (read-secret (:secrets-dir config)
                                                            "database-password")
                            :telemetry-database-password
                            (read-secret (:secrets-dir config) "telemetry-database-password"))]
          (database! config)
          (infrastructure! config)
          (retry-bounded "Temporal"
                         #((requiring-resolve 'portal.workflows.client/ensure-namespace!) config))
          (seed! config)))
    (throw (ex-info "Unknown bootstrap phase" {:code :unknown-bootstrap-phase}))))
