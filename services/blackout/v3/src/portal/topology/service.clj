(ns portal.topology.service
  (:require [portal.ids :as ids]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]))

(defn- canonical-id [value] (str (d/uuid value)))

(defn- graph-fields [row]
  (assoc row :nodes (mapv #(select-keys % [:id :x :y]) (:nodes row))
             :edges (mapv #(select-keys % [:id :source :target]) (:edges row))))

(defn- canonical-graph [row]
  (let [row (graph-fields row)
        nodes (mapv #(update % :id canonical-id) (:nodes row))]
    (when-not (= (count nodes) (count (set (map :id nodes))))
      (d/fail! 400 :duplicate-node "Идентификаторы узлов должны быть уникальны"))
    (assoc row :nodes nodes
               :edges (mapv #(-> % (update :source canonical-id) (update :target canonical-id))
                            (:edges row)))))

(defn- display-graph [row]
  ;; Preserve the original node spellings when an old graph needs manual repair.
  (try (canonical-graph row)
       (catch clojure.lang.ExceptionInfo e
         (if (#{:duplicate-node :invalid-id} (:code (ex-data e)))
           (assoc (graph-fields row) :invalid-graph true)
           (throw e)))))

(defn page [ds member query]
  (update (d/entity-page ds member "topology_versions" query
            (when (= "published" (get query "status")) " AND status='published'"))
          :items #(mapv display-graph %)))

(defn get! [ds member id]
  (display-graph (d/entity! ds member "topology_versions" id)))

(defn validate-graph!
  [tx member district row]
  (d/validate! [:map [:nodes [:vector {:max 1000} [:map [:id :string] [:x number?] [:y number?]]]]
                [:edges
                 [:vector {:max 5000} [:map [:id :string] [:source :string] [:target :string]]]]]
               row)
  (let [{:keys [nodes edges] :as graph} (canonical-graph row)
        ids (set (map :id nodes))]
    (when-not (= (count edges) (count (set (map :id edges))))
      (d/fail! 400 :duplicate-edge "Идентификаторы связей должны быть уникальны"))
    (doseq [asset (d/entities! tx member "assets" ids)]
      (when-not (= district (:district-id asset))
        (d/fail! 400 :district-mismatch "Узел относится к другому району")))
    (doseq [{:keys [source target]} edges]
      (when-not (and (contains? ids source) (contains? ids target) (not= source target))
        (d/fail! 400 :invalid-edge "Связь должна соединять два узла схемы")))
    graph))

(defn create!
  [ds member body]
  (org/require-role! member d/engineering)
  (db/with-transaction [tx ds]
    (let
      [district (org/require-district! tx member (:district-id body))
       graph (validate-graph! tx member district body)
       row
       (db/execute-one!
        tx
        ["INSERT INTO topology_versions(id,organization_id,district_id,author_id,nodes,edges) VALUES (?,?,?,?,?,?) RETURNING *"
         (ids/uuid7) (:organization-id member) district (:user-id member)
         (db/jsonb (:nodes graph)) (db/jsonb (:edges graph))])]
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
      (let
        [graph (validate-graph! tx member (:district-id row) body)
         updated
         (db/execute-one!
          tx
          ["UPDATE topology_versions SET nodes=?,edges=?,version=version+1 WHERE id=? RETURNING *"
           (db/jsonb (:nodes graph)) (db/jsonb (:edges graph)) (:id row)])]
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
      (let [graph (validate-graph! tx member (:district-id row) row)]
        (db/write!
         tx
         ["UPDATE topology_versions SET status='superseded' WHERE organization_id=? AND district_id=? AND status='published'"
          (:organization-id member) (:district-id row)])
        (let [updated (db/execute-one!
                       tx
                       ["UPDATE topology_versions SET status='published',published_at=now(),version=version+1,
                                nodes=?,edges=? WHERE id=? RETURNING *"
                        (db/jsonb (:nodes graph)) (db/jsonb (:edges graph)) (:id row)])]
          (d/audit-event! tx member (:district-id row) "topology" (:id row)
                          "published" {:version (:version updated)})
          updated)))))

(defn impact!
  [ds member id body]
  (let [row (canonical-graph (d/entity! ds member "topology_versions" id))
        disabled-ids (get body :disabled-asset-ids [])
        _ (d/validate! [:vector :string] disabled-ids)
        disabled (set (map canonical-id disabled-ids))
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
