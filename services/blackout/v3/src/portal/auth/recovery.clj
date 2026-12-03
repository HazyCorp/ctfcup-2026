(ns portal.auth.recovery
  (:require [portal.db :as db])
  (:import [java.security MessageDigest SecureRandom]
           [java.util Base64 HexFormat]))

(defn random-code []
  (let [bytes (byte-array 32)]
    (.nextBytes (SecureRandom.) bytes)
    (.encodeToString (.withoutPadding (Base64/getUrlEncoder)) bytes)))

(defn digest [^String code]
  (.formatHex (HexFormat/of)
              (.digest (MessageDigest/getInstance "SHA-256") (.getBytes code "UTF-8"))))

(defn invalidate-credentials!
  "The caller holds the user row lock throughout the password change."
  [tx user-id]
  (db/execute! tx ["UPDATE password_reset_codes SET used_at=now() WHERE user_id=? AND used_at IS NULL" user-id])
  (db/execute! tx ["DELETE FROM spring_session WHERE principal_name=?" (str user-id)])
  (db/execute! tx ["DELETE FROM oauth2_authorization WHERE principal_name=?" (str user-id)])
  (db/execute! tx ["DELETE FROM oauth2_authorization_consent WHERE principal_name=?" (str user-id)]))
