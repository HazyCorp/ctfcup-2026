(ns portal.auth.keys
  (:require [portal.json :as json]
            [clojure.java.io :as io])
  (:import [com.nimbusds.jose.jwk JWKSet RSAKey]
           [com.nimbusds.jose.jwk.source JWKSource]
           [com.nimbusds.jose.jwk.gen RSAKeyGenerator]
           [java.nio.file Files StandardCopyOption StandardOpenOption LinkOption]
           [java.nio.file.attribute PosixFilePermissions]
           [java.nio.channels FileChannel]
           [java.time Instant]
           [java.util UUID ArrayList]))

(def retention-seconds 172800)

(defn current [config] (RSAKey/parse (slurp (io/file (:secrets-dir config) "oidc-jwk.json"))))

(defn- retained
  [config]
  (let [directory (io/file (:secrets-dir config) "oidc-public")
        now (.getEpochSecond (Instant/now))]
    (if (.isDirectory directory)
      (for [file (.listFiles directory)
            :when (.endsWith (.getName file) ".json")
            :let [record (json/parse-string (slurp file) true)]
            :when (> (long (:retire_after record)) now)]
        (RSAKey/parse (json/generate-string (:jwk record))))
      [])))

(defn source
  [config signing?]
  (reify
   JWKSource
     (get [_ selector _]
       (let [active (current config)
             keys (if signing?
                    [active]
                    (vals (into {(.getKeyID active) active}
                                (map (fn [key] [(.getKeyID key) key]))
                                (retained config))))]
         (.select selector (JWKSet. (ArrayList. keys)))))))

(defn- atomic-write!
  [directory filename contents owner]
  (let [target (.toPath (io/file directory filename))
        temporary (Files/createTempFile (.toPath (io/file directory))
                                        ".oidc-"
                                        ".tmp"
                                        (into-array java.nio.file.attribute.FileAttribute
                                                    [(PosixFilePermissions/asFileAttribute
                                                      (PosixFilePermissions/fromString
                                                       "rw-------"))]))]
    (try (Files/writeString temporary contents (into-array java.nio.file.OpenOption []))
         (Files/setOwner temporary owner)
         (with-open [channel (FileChannel/open temporary
                                               (into-array java.nio.file.OpenOption
                                                           [StandardOpenOption/WRITE]))]
           (.force channel true))
         (Files/move temporary
                     target
                     (into-array java.nio.file.CopyOption
                                 [StandardCopyOption/ATOMIC_MOVE
                                  StandardCopyOption/REPLACE_EXISTING]))
         (finally (Files/deleteIfExists temporary)))))

(defn rotate!
  "Explicit operator action. The retired private key is archived for 48 hours, then
   deleted; the public keyring keeps old JWTs verifiable."
  [config]
  (let [directory (:secrets-dir config)
        lock-path (.toPath (io/file directory ".oidc-rotation.lock"))]
    (with-open [channel (FileChannel/open lock-path
                                          (into-array java.nio.file.OpenOption
                                                      [StandardOpenOption/CREATE
                                                       StandardOpenOption/WRITE]))
                lock (.lock channel)]
      (let [old (current config)
            owner (Files/getOwner (.toPath (io/file directory "oidc-jwk.json"))
                                  (make-array LinkOption 0))
            public-directory (io/file directory "oidc-public")
            _ (.mkdirs public-directory)
            _ (Files/setOwner (.toPath public-directory) owner)
            _ (Files/setPosixFilePermissions (.toPath public-directory)
                                             (PosixFilePermissions/fromString "rwx------"))
            new (-> (RSAKeyGenerator. 2048)
                    (.keyID (str (UUID/randomUUID)))
                    (.generate))
            retire-after (+ (.getEpochSecond (Instant/now)) retention-seconds)]
        ;; Persist the new public key before publishing. A crash in between keeps the
        ;; old key active; we retire it after seven days.
        (atomic-write! public-directory
                       (str (.getKeyID old) ".json")
                       (json/generate-string
                        {:retire_after retire-after
                         :jwk (json/parse-string (.toJSONString (.toPublicJWK old)) true)})
                       owner)
        (atomic-write! directory "oidc-jwk.json" (.toJSONString new) owner)
        {:event "oidc_key_rotated"
         :kid (.getKeyID new)
         :previous_kid (.getKeyID old)
         :retire_after retire-after}))))
