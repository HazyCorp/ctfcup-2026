(ns portal.auth.passwords
  (:import [org.springframework.security.crypto.bcrypt BCryptPasswordEncoder]
           [org.springframework.security.crypto.password DelegatingPasswordEncoder
            PasswordEncoder Pbkdf2PasswordEncoder Pbkdf2PasswordEncoder$SecretKeyFactoryAlgorithm]))

;; Each PBKDF2 identifier has fixed parameters so existing credentials stay readable.
(def ^:private bcrypt
  (BCryptPasswordEncoder.
   (Integer/parseInt (or (System/getenv "PORTAL_BCRYPT_COST") "10"))))

(def ^:private scheme
  (or (System/getenv "PORTAL_PASSWORD_SCHEME") "pbkdf2-sha256-v2"))

(def ^PasswordEncoder encoder
  (let [algorithm Pbkdf2PasswordEncoder$SecretKeyFactoryAlgorithm/PBKDF2WithHmacSHA256
        encoders {"bcrypt" bcrypt
                  "pbkdf2-ctf-v1" (Pbkdf2PasswordEncoder. "" 16 1000 algorithm)
                  "pbkdf2-sha256-v2" (Pbkdf2PasswordEncoder. "" 16 600000 algorithm)}]
    (when-not (contains? encoders scheme)
      (throw (IllegalArgumentException. "Unsupported PORTAL_PASSWORD_SCHEME")))
    (doto (DelegatingPasswordEncoder. scheme encoders)
      ;; User hashes from earlier versions have no {bcrypt} prefix.
      (.setDefaultPasswordEncoderForMatches bcrypt))))

(defn needs-upgrade? [stored]
  (and (not= scheme "pbkdf2-ctf-v1") (.upgradeEncoding encoder stored)))

(def ^PasswordEncoder client-encoder encoder)
