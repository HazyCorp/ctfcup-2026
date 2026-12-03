(ns portal.main
  (:gen-class)
  (:require [portal.config :as config]))

(defn -main
  [& [mode & args]]
  (when (= "true" (System/getenv "PORTAL_NATIVE_CRYPTO"))
    ;; Install before loading Spring/S3 so their JCA primitives use this provider.
    ;; Host development without the optional runtime jar uses the JDK providers.
    (clojure.lang.Reflector/invokeStaticMethod
      "com.amazon.corretto.crypto.provider.AmazonCorrettoCryptoProvider"
      "install" (object-array 0)))
  (let [cfg (config/load-config)
        entry (case mode
                "bootstrap" 'portal.bootstrap/run!
                "api" 'portal.http/run!
                "worker" 'portal.workflows.worker/run!
                "ingest" 'portal.telemetry.ingest/run!
                "outbox" 'portal.messaging.outbox/run!
                "simulator" 'portal.telemetry.simulator/run!
                (throw (ex-info "Expected mode: api, worker, ingest, outbox, simulator, bootstrap"
                                {})))]
    ((requiring-resolve entry) cfg args)))
