(ns portal.telemetry.simulator
  (:refer-clojure :exclude [run!])
  (:require [portal.json :as json]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.messaging.nats :as nats]
            [portal.organizations.service :as org])
  (:import (java.util UUID)
           (java.time Instant)))

(defn tick!
  [ds connection]
  (let
    [organization-id (:organization-id org/demo-ids)
     assets
     (db/execute!
      ds
      ["SELECT a.id,a.district_id,a.type,a.designation FROM assets a JOIN telemetry_sources s ON s.organization_id=a.organization_id AND s.district_id=a.district_id WHERE a.organization_id=? AND s.source_id='simulator' AND s.enabled ORDER BY a.id LIMIT 100"
       organization-id])
     district-counts (frequencies (map :district-id assets))]
    (doseq [asset assets]
      (when-let
        [source
         (db/execute-one!
          ds
          ["UPDATE telemetry_sources SET last_sequence=last_sequence+1,updated_at=now() WHERE organization_id=? AND district_id=? AND source_id='simulator' AND enabled RETURNING epoch,last_sequence"
           organization-id (:district-id asset)])]
        (let
          [id (UUID/randomUUID)
           cycle (quot (dec (:last-sequence source)) (get district-counts (:district-id asset)))
           fault-cycle (mod cycle 150)
           switch? (= "switch" (:type asset))
           fault? (and switch? (< fault-cycle 10))
           value (if switch?
                   (if fault? 0.0 1.0)
                   (+ 10.0 (* 0.2 (Math/sin (/ (:last-sequence source) 10.0)))))
           payload
           (cond-> {:event_id (str id)
                    :organization_id (str organization-id)
                    :district_id (str (:district-id asset))
                    :source_id "simulator"
                    :asset_id (str (:id asset))
                    :epoch (:epoch source)
                    :sequence (:last-sequence source)
                    :measured_at (str (Instant/now))
                    :value value
                    :unit (if switch? "state" "kV")
                    :quality "good"}
             (and switch? (zero? fault-cycle))
             (assoc
              :incident
              {:title (str "Автоматическое отключение: "
                           (subs (:designation asset) 0 (min 160 (count (:designation asset)))))
               :description
               "Встроенный симулятор зафиксировал отключение аппарата. Фактическое восстановление подтверждается отдельным измерением; инцидент закрывает диспетчер после проверки."
               :priority "high"}))]
          (when (:incident payload)
            (db/execute!
             ds
             ["INSERT INTO simulator_incident_packets(event_id,packet_hash) VALUES (?,sha256(convert_to(?::jsonb::text,'UTF8')))"
              id (db/jsonb payload)]))
          (nats/publish! connection
                         (str "telemetry." organization-id "." (:district-id asset) ".simulator")
                         id
                         payload))))))

(defn run!
  [cfg _]
  (with-open [ds (db/datasource cfg)]
    (loop []
      (try (with-open [connection (nats/connect cfg "simulator")]
             (loop []
               (tick! ds connection)
               (Thread/sleep (Long/parseLong (or (System/getenv "SIMULATOR_INTERVAL_MS") "2000")))
               (recur)))
           (catch InterruptedException e (throw e))
           (catch Exception _
             (binding [*out* *err*]
               (log/log!
                {:service "simulator" :event "reconnect" :error_code "dependency_unavailable"}))
             (Thread/sleep 1000)))
      (recur))))
