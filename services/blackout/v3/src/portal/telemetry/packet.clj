(ns portal.telemetry.packet
  (:require [malli.core :as m]
            [portal.db :as db]
            [portal.organizations.service :as org])
  (:import (java.time Instant)))

(def ^:private valid-measurement?
  (m/validator
   [:map [:event_id :string] [:district_id :string] [:source_id [:re #"^[A-Za-z0-9_-]{1,64}$"]]
    [:asset_id :string] [:epoch [:int {:min 0 :max Long/MAX_VALUE}]]
    [:sequence [:int {:min 0 :max Long/MAX_VALUE}]] [:measured_at :string]
    [:value :double] [:unit [:string {:max 32}]] [:quality [:enum "good" "uncertain" "bad" "invalid"]]]))

(defn simulator-source? [oid source]
  (and (= oid (:organization-id org/demo-ids)) (= "simulator" source)))

(defn measurement!
  "Validate the public measurement and return only fields owned by its sender."
  [oid input]
  (let [input (if (number? (:value input)) (update input :value double) input)]
    (when-not (and (valid-measurement? input) (Double/isFinite (:value input)))
      (org/fail! 400 :invalid_telemetry "Некорректный пакет телеметрии."))
    (when (and (:organization_id input) (not= (str oid) (:organization_id input)))
      (org/fail! 403 :forbidden "Источник не имеет доступа к организации."))
    (doseq [field [:event_id :district_id :asset_id]] (org/uuid (get input field)))
    (try (Instant/parse (:measured_at input))
         (catch Exception _
           (org/fail! 400 :invalid_timestamp "Некорректное время измерения.")))
    (assoc (select-keys input [:event_id :district_id :source_id :asset_id :epoch :sequence
                               :measured_at :value :unit :quality])
           :organization_id (str oid))))

(defn require-source! [tx oid payload]
  (when-not
    (db/execute-one!
     tx
     ["SELECT a.id FROM assets a JOIN telemetry_sources s ON s.organization_id=a.organization_id AND s.district_id=a.district_id WHERE a.id=? AND a.organization_id=? AND a.district_id=? AND s.source_id=? AND s.enabled"
      (org/uuid (:asset_id payload)) oid (org/uuid (:district_id payload)) (:source_id payload)])
    (org/fail! 404 :not_found "Источник или оборудование не найдены.")))

(defn simulator-incident? [ds payload]
  (and (:incident payload)
       (simulator-source? (org/uuid (:organization_id payload)) (:source_id payload))
       (db/execute-one!
        ds
        ["SELECT event_id FROM simulator_incident_packets WHERE event_id=? AND packet_hash=sha256(convert_to(?::jsonb::text,'UTF8'))"
         (org/uuid (:event_id payload)) (db/jsonb payload)])))
