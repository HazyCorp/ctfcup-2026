(ns portal.auth.passwords
  (:import [org.springframework.security.crypto.bcrypt BCryptPasswordEncoder]
           [org.springframework.security.crypto.password DelegatingPasswordEncoder
            PasswordEncoder Pbkdf2PasswordEncoder Pbkdf2PasswordEncoder$SecretKeyFactoryAlgorithm]))

;; Deliberately cheap CTF profile. Version the PBKDF2 identifier so its parameters
;; never silently change for existing hashes. SHA-256 uses the JDK's optimized
;; provider; the salt is 128 bits and the derived key is 256 bits.
;; This is not a production password policy.
(def ^:private legacy
  (BCryptPasswordEncoder.
   (Integer/parseInt (or (System/getenv "PORTAL_BCRYPT_COST") "4"))))

(def ^PasswordEncoder encoder
  (let [scheme (or (System/getenv "PORTAL_PASSWORD_SCHEME") "pbkdf2-ctf-v1")
        encoders {"bcrypt" legacy
                  "pbkdf2-ctf-v1"
                  (Pbkdf2PasswordEncoder. "" 16 1000
                    Pbkdf2PasswordEncoder$SecretKeyFactoryAlgorithm/PBKDF2WithHmacSHA256)}]
    (when-not (contains? encoders scheme)
      (throw (IllegalArgumentException. "Unsupported PORTAL_PASSWORD_SCHEME")))
    (doto (DelegatingPasswordEncoder. scheme encoders)
      ;; User hashes from earlier versions have no {bcrypt} prefix.
      (.setDefaultPasswordEncoderForMatches legacy))))

;; SAS and interactive login use exactly the same versioned hash formats.
(def ^PasswordEncoder client-encoder encoder)
