(ns portal.main (:gen-class) (:require [portal.config :as config]))
(defn -main [& [mode & args]]
  (let [cfg (config/load-config)
        entry (case mode
                "bootstrap" 'portal.bootstrap/run!
                "api" 'portal.http/run!
                "worker" 'portal.workflows.worker/run!
                "ingest" 'portal.telemetry.ingest/run!
                "outbox" 'portal.messaging.outbox/run!
                "simulator" 'portal.telemetry.simulator/run!
                (throw (ex-info "Expected mode: api, worker, ingest, outbox, simulator, bootstrap" {})))]
    ((requiring-resolve entry) cfg args)))
