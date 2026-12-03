(ns portal.ids
  (:import [java.util UUID]))

(defn uuid7
  "Time-local database IDs (RFC 9562), with 74 random bits. Never use as a
   password, reset token or session secret. Existing IDs remain valid."
  ^UUID []
  (let [random (UUID/randomUUID)]
    (UUID. (bit-or (bit-shift-left (System/currentTimeMillis) 16)
                  0x7000 (bit-and (.getMostSignificantBits random) 0xfff))
           (.getLeastSignificantBits random))))
