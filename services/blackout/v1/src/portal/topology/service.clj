(ns portal.topology.service
  (:require [portal.ids :as ids]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.util UUID)))

(defn list! [ds member] (d/list-entities ds member "topology_versions"))

(defn validate-graph!
  [tx member district {:keys [nodes edges]}]
  (d/validate! [:map [:nodes [:vector {:max 1000} [:map [:id :string] [:x number?] [:y number?]]]]
                [:edges
                 [:vector {:max 5000} [:map [:id :string] [:source :string] [:target :string]]]]]
               {:nodes nodes :edges edges})
  (let [ids (set (map :id nodes))
        edge-ids (map :id edges)]
    (when-not (and (= (count ids) (count nodes)) (= (count edge-ids) (count (set edge-ids))))
      (d/fail! 400 :duplicate-node "Идентификаторы узлов и связей должны быть уникальны"))
    (doseq [asset (d/entities! tx member "assets" ids)]
      (when-not (= district (:district-id asset))
        (d/fail! 400 :district-mismatch "Узел относится к другому району")))
    (doseq [{:keys [source target]} edges]
      (when-not (and (contains? ids source) (contains? ids target) (not= source target))
        (d/fail! 400 :invalid-edge "Связь должна соединять два узла схемы")))))

(defn create!
  [ds member body]
  (org/require-role! member d/engineering)
  (db/with-transaction [tx ds]
    (let
      [district (org/require-district! tx member (:district-id body))
       _ (validate-graph! tx member district body)
       row
       (db/execute-one!
        tx
        ["INSERT INTO topology_versions(id,organization_id,district_id,author_id,nodes,edges) VALUES (?,?,?,?,?,?) RETURNING *"
         (ids/uuid7) (:organization-id member) district (:user-id member)
         (db/jsonb (:nodes body)) (db/jsonb (:edges body))])]
      (d/audit-event! tx member district "topology" (:id row) "created" {:version 1})
      row)))

(defn update!
  [ds member id body]
  (org/require-role! member d/engineering)
  (db/with-transaction [tx ds]
    (let [row (d/entity! tx member "topology_versions" id true)]
      (d/require-version! row (:version body))
      (when-not (= "draft" (:status row))
        (d/fail! 409 :immutable-topology "Создайте новый черновик опубликованной схемы"))
      (validate-graph! tx member (:district-id row) body)
      (let
        [updated
         (db/execute-one!
          tx
          ["UPDATE topology_versions SET nodes=?,edges=?,version=version+1 WHERE id=? RETURNING *"
           (db/jsonb (:nodes body)) (db/jsonb (:edges body)) (:id row)])]
        (d/audit-event! tx
                        member
                        (:district-id row)
                        "topology" (:id row)
                        "updated" {:version (:version updated)})
        updated))))

(defn publish!
  [ds member id body]
  (org/require-role! member d/engineering)
  (db/with-transaction [tx ds]
    (let [row (d/entity! tx member "topology_versions" id true)]
      (db/execute! tx ["SELECT id FROM districts WHERE id=? FOR UPDATE" (:district-id row)])
      (d/require-version! row (:version body))
      (when-not (= "draft" (:status row))
        (d/fail! 409 :invalid-state "Публикация доступна только для черновика"))
      (validate-graph! tx member (:district-id row) row)
      (db/write!
       tx
       ["UPDATE topology_versions SET status='superseded' WHERE organization_id=? AND district_id=? AND status='published'"
        (:organization-id member) (:district-id row)])
      (let
        [updated
         (db/execute-one!
          tx
          ["UPDATE topology_versions SET status='published',published_at=now(),version=version+1 WHERE id=? RETURNING *"
           (:id row)])]
        (d/audit-event! tx
                        member
                        (:district-id row)
                        "topology" (:id row)
                        "published" {:version (:version updated)})
        updated))))

(defn impact!
  [ds member id body]
  (let [row (d/entity! ds member "topology_versions" id)
        disabled (set (:disabled-asset-ids body))
        nodes (set (map :id (:nodes row)))
        _ (when-not (every? nodes disabled)
            (d/fail! 400 :invalid-node "Отключаемый узел отсутствует в схеме"))
        assets (d/entities! ds member "assets" nodes)
        sources (set (map #(str (:id %)) (filter #(= "substation" (:type %)) assets)))
        adjacency (reduce (fn [m {:keys [source target]}]
                            (if (or (disabled source) (disabled target))
                              m
                              (-> m
                                  (update source (fnil conj #{}) target)
                                  (update target (fnil conj #{}) source))))
                          {}
                          (:edges row))
        connected (loop [pending (vec (remove disabled sources))
                         visited #{}]
                    (if-let [node (peek pending)]
                      (if (visited node)
                        (recur (pop pending) visited)
                        (recur (into (pop pending) (remove visited (get adjacency node)))
                               (conj visited node)))
                      visited))]
    {:topology-id (:id row)
     :assumed-disabled (vec disabled)
     :disconnected-consumers
     (mapv :id (filter #(and (= "consumer" (:type %)) (not (connected (str (:id %))))) assets))
     :connected-asset-ids (vec connected)}))
