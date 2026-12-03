(ns portal.bootstrap.demo
  (:require [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.util UUID)))

(defn seed-demo!
  [ds]
  (jdbc/with-transaction [tx ds]
    (db/execute! tx ["SELECT pg_advisory_xact_lock(734967204)"])
    (db/execute!
     tx
     ["INSERT INTO telemetry_sources(organization_id,district_id,source_id) SELECT organization_id,id,'simulator' FROM districts WHERE id=? ON CONFLICT DO NOTHING"
      (:district-id org/demo-ids)])
    (if (db/execute-one! tx ["SELECT phase FROM bootstrap_state WHERE phase='demo-domain'"])
      {:created? false}
      (let [{:keys [user-id organization-id district-id]} org/demo-ids
            member {:user-id user-id :organization-id organization-id}
            asset-data [["00000000-0000-4000-8000-000000000101" "ПС Северная" "substation" 0 100]
                        ["00000000-0000-4000-8000-000000000102" "QF-101" "switch" 250 100]
                        ["00000000-0000-4000-8000-000000000103" "Т-1" "transformer" 500 100]
                        ["00000000-0000-4000-8000-000000000104" "Фидер 10 кВ" "line" 750 100]
                        ["00000000-0000-4000-8000-000000000105" "Жилой квартал" "consumer" 1000
                         100]]
            topology-id (UUID/fromString "00000000-0000-4000-8000-000000000110")
            incident-id (UUID/fromString "00000000-0000-4000-8000-000000000120")]
        (when-not (db/execute-one! tx ["SELECT id FROM organizations WHERE id=?" organization-id])
          (throw (ex-info "Demo identity must be seeded before domain" {})))
        (doseq [[id designation type] asset-data]
          (db/execute!
           tx
           ["INSERT INTO assets(id,organization_id,district_id,designation,type,parameters) VALUES (?,?,?,?,?,?)"
            (UUID/fromString id) organization-id district-id designation type
            (db/jsonb {:nominal_voltage_kv 10})])
          (d/audit-event! tx
                          member
                          district-id
                          "asset" (UUID/fromString id)
                          "created" {:source "demo"}))
        (db/execute!
         tx
         ["INSERT INTO topology_versions(id,organization_id,district_id,author_id,status,nodes,edges,published_at) VALUES (?,?,?,?,'published',?,?,now())"
          topology-id organization-id district-id user-id
          (db/jsonb (mapv (fn [[id _ _ x y]] {:id id :x x :y y}) asset-data))
          (db/jsonb (mapv (fn [[[a] [b]]] {:id (str a "/" b) :source a :target b})
                          (partition 2 1 asset-data)))])
        (db/execute!
         tx
         ["INSERT INTO incidents(id,organization_id,district_id,asset_id,title,description,priority,author_id,affected_consumers) VALUES (?,?,?,?,?,?,'high',?,120)"
          incident-id organization-id district-id
          (UUID/fromString "00000000-0000-4000-8000-000000000104") "Отклонение напряжения на фидере"
          "Демонстрационная авария. Требуется оценка оборудования и назначение работ." user-id])
        (d/audit-event! tx member district-id "incident" incident-id "created" {:source "demo"})
        (db/execute! tx ["INSERT INTO bootstrap_state(phase) VALUES ('demo-domain')"])
        {:created? true}))))
