(ns portal.bootstrap.secret-views
  (:require [clojure.java.io :as io])
  (:import (java.nio.file Files LinkOption StandardCopyOption)
           (java.nio.file.attribute FileAttribute PosixFilePermissions)))

(def db-modes ["api" "worker" "ingest" "outbox" "simulator"])
(def history-modes ["api" "ingest"])
(defn db-password [mode] (str "runtime-" mode "-db-password"))
(defn history-password [mode] (str "runtime-" mode "-history-password"))

(defn permissions! [file mode]
  (Files/setPosixFilePermissions (.toPath (io/file file)) (PosixFilePermissions/fromString mode)))

(defn app-owner! [file]
  (when (= "true" (System/getenv "PORTAL_CHOWN_SECRETS"))
    (doseq [k ["unix:uid" "unix:gid"]]
      (Files/setAttribute (.toPath (io/file file)) k (int 10001) (make-array LinkOption 0)))))

(defn import-file!
  "Adopt an existing secret once. Legacy volumes are mounted read-only."
  [directory legacy-dir filename ensure-file!]
  (let [old (io/file legacy-dir filename)]
    (when (.isFile old)
      (ensure-file! directory filename #(.strip (slurp old))))))

(defn signing-dir! [directory signing-dir generate ensure-file!]
  (let [target (io/file signing-dir)]
    (.mkdirs target)
    (doseq [name ["oidc-public" "oidc-jwk.json"]
            :let [old (io/file directory name) new (io/file target name)]
            :when (and (.exists old) (not (.exists new)))]
      (Files/move (.toPath old) (.toPath new) (into-array StandardCopyOption [StandardCopyOption/ATOMIC_MOVE])))
    (ensure-file! target "oidc-jwk.json" generate)
    (when (not= (io/file directory) target)
      (app-owner! target)
      (permissions! target "rwx------"))
    (doseq [entry ["oidc-jwk.json" "oidc-public"]
            :let [path (io/file target entry)]
            :when (.exists path)
            file (file-seq path)]
      (app-owner! file)
      (permissions! file (if (.isDirectory file) "rwx------" "rw-------")))))

(defn- project! [directory view item app?]
  (let [[source name] (if (string? item) [item item] item)
        path (.toPath (io/file view name))
        original (.toPath (io/file directory source))]
    (when-not (and (.isFile (.toFile path)) (= -1 (Files/mismatch original path)))
      (let [tmp (Files/createTempFile (.toPath view) ".view-" ".tmp" (make-array FileAttribute 0))]
        (try
          (Files/copy original tmp (into-array StandardCopyOption [StandardCopyOption/REPLACE_EXISTING]))
          (when app? (app-owner! (.toFile tmp)))
          (permissions! (.toFile tmp) (if app? "r--------" "r--r--r--"))
          (Files/move tmp path (into-array StandardCopyOption [StandardCopyOption/ATOMIC_MOVE
                                                                StandardCopyOption/REPLACE_EXISTING]))
          (finally (Files/deleteIfExists tmp)))))))

(defn write! [directory]
  (let [runtime-db (map db-password db-modes)
        runtime-history (map history-password history-modes)
        api-storage ["s3-access-key" "s3-secret-key"]
        modes {"database" (concat ["database-password" "telemetry-database-password"
                                   "postgres-password" "temporal-password"] runtime-db runtime-history)
               "seed" ["database-password"]
               "infrastructure" (concat ["database-password" "garage-admin-token"
                                         "nats-bootstrap-password" "s3-cleanup-access-key"
                                         "s3-cleanup-secret-key"] api-storage)
               "api" (concat [[(db-password "api") "database-password"]
                              [(history-password "api") "telemetry-database-password"]
                              "nats-health-password" "s3-encryption-key" "metrics-token"] api-storage)
               "worker" [[(db-password "worker") "database-password"]]
               "ingest" [[(db-password "ingest") "database-password"]
                         [(history-password "ingest") "telemetry-database-password"]
                         ["s3-cleanup-access-key" "s3-access-key"]
                         ["s3-cleanup-secret-key" "s3-secret-key"] "nats-ingest-password"]
               "outbox" [[(db-password "outbox") "database-password"] "nats-outbox-password"]
               "simulator" [[(db-password "simulator") "database-password"] "nats-simulator-password"]
               "postgres" ["postgres-password"]
               "temporal" ["temporal-password"]
               "garage" ["garage.toml"]
               "nats" [["nats-v3.conf" "nats.conf"]]
               "grafana" ["grafana-password"]
               "prometheus" ["metrics-token"]}
        app-views #{"api" "worker" "ingest" "outbox" "simulator" "database" "seed" "infrastructure"}]
    (doseq [[component items] modes]
      (let [view (io/file directory "views" component)
            expected (set (map #(if (string? %) % (second %)) items))]
        (.mkdirs view)
        (permissions! view "rwxr-xr-x")
        (doseq [item items] (project! directory view item (contains? app-views component)))
        (doseq [file (.listFiles view) :when (not (contains? expected (.getName file)))]
          (Files/delete (.toPath file)))))
    (let [operator (io/file directory "operator")]
      (.mkdirs operator)
      (app-owner! operator)
      (permissions! operator "rwx------"))))
