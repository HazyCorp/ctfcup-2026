(ns portal.domain
  (:require [portal.db :as db] [portal.domain-support :as d]
            [portal.organizations.service :as org] [portal.organizations.members :as members]
            [portal.assets.service :as assets] [portal.incidents.service :as incidents]
            [portal.workorders.service :as workorders]
            [portal.workorders.planned :as planned]
            [portal.topology.service :as topology]
            [portal.switching.service :as switching]
            [portal.shifts.service :as shifts]
            [portal.telemetry.store :as telemetry]
            [cheshire.core :as json]
            [next.jdbc :as jdbc])
  (:import (java.util UUID)))

(defn access-entity! [ds member owner-type id]
  (case owner-type
    "asset" (assets/get! ds member id)
    "incident" (incidents/get! ds member id)
    "workorder" (workorders/get! ds member id)
    (d/fail! 400 :invalid-owner "Неизвестный тип владельца вложения")))
(defn- response [status value] {:status status :body value})
(defn- list-handler [ds f]
  (fn [request] (response 200 {:items (f ds (d/context! ds request))})))
(defn- create-handler [ds f]
  (fn [request] (response 201 (f ds (d/context! ds request) (d/body request)))))
(defn- get-handler [ds f]
  (fn [request] (response 200 (f ds (d/context! ds request) (get-in request [:path-params :id])))))
(defn- update-handler [ds f status]
  (fn [request] (response status (f ds (d/context! ds request) (get-in request [:path-params :id]) (d/body request)))))
(defn audit [ds member]
  (let [[scope & params] (org/district-scope member "district_id")]
    (db/execute! ds (into [(str "SELECT * FROM audit WHERE organization_id=? AND "
                                (if (:all-districts member) "TRUE" scope) " ORDER BY created_at DESC,id LIMIT 500") (:organization-id member)] params))))
(defn events [ds request]
  (d/context! ds request)
  (let [response (:servlet-response request)]
    (.setStatus response 200)
    (.setContentType response "text/event-stream; charset=utf-8")
    (.setHeader response "Cache-Control" "no-cache, no-store")
    (.setHeader response "X-Accel-Buffering" "no")
    (try
      (let [writer (.getWriter response)]
        ;; Bounded streams reconnect through the same session; membership is re-read
        ;; when the token is refreshed, not on every event.
        (dotimes [_ 25]
          (d/context! ds request)
          (.write writer "event: invalidate\ndata: {}\n\n")
          (.flush writer)
          (.flushBuffer response)
          (Thread/sleep 1000)))
      (catch java.io.IOException _ nil)
      (catch clojure.lang.ExceptionInfo _ nil))
    {:status 200 :body nil}))
(defn routes [ds config]
  [["/api/districts" {:get (list-handler ds members/districts) :post (create-handler ds members/create-district!)}]
   ["/api/members" {:get (list-handler ds members/list!) :post (create-handler ds members/create!)}]
   ["/api/members/:id" {:put (update-handler ds members/update! 200)}]
   ["/api/assets" {:get (fn [r] (response 200 {:items (assets/search! ds (d/context! ds r) (get-in r [:query-params "q"]))})) :post (create-handler ds assets/create!)}]
   ["/api/assets/export" {:conflicting true :get (fn [r] (assets/export! ds (d/context! ds r) (get-in r [:query-params "q"])))}]
   ["/api/assets/:id" {:conflicting true :get (get-handler ds assets/get!) :put (update-handler ds assets/update! 200)}]
   ["/api/incidents" {:get (list-handler ds incidents/list!) :post (create-handler ds incidents/create!)}]
   ["/api/incidents/:id" {:get (get-handler ds incidents/get!) :put (update-handler ds incidents/update! 200)}]
   ["/api/workorders" {:get (list-handler ds workorders/list!) :post (create-handler ds workorders/create!)}]
   ["/api/workorders/:id" {:get (get-handler ds workorders/get!)}]
   ["/api/workorders/:id/actions" {:post (update-handler ds workorders/action! 202)}]
   ["/api/topology" {:get (list-handler ds topology/list!) :post (create-handler ds topology/create!)}]
   ["/api/topology/:id" {:put (update-handler ds topology/update! 200)}]
   ["/api/topology/:id/publish" {:post (update-handler ds topology/publish! 200)}]
   ["/api/topology/:id/impact" {:post (update-handler ds topology/impact! 200)}]
   ["/api/switching" {:get (list-handler ds switching/list!) :post (create-handler ds switching/create!)}]
   ["/api/switching/:id" {:get (get-handler ds switching/get!) :put (update-handler ds switching/update! 200)}]
   ["/api/switching/:id/approve" {:post (update-handler ds switching/approve! 200)}]
   ["/api/switching/:id/actions" {:post (update-handler ds switching/action! 202)}]
   ["/api/planned-outages" {:get (list-handler ds planned/list!) :post (create-handler ds planned/create!)}]
   ["/api/planned-outages/:id/actions" {:post (update-handler ds planned/action! 202)}]
   ["/api/shifts" {:get (list-handler ds shifts/list!) :post (create-handler ds shifts/create!)}]
   ["/api/shifts/:id/accept" {:post (update-handler ds shifts/accept! 200)}]
   ["/api/telemetry" {:get (list-handler ds telemetry/latest)}]
   ["/api/assets/:id/measurements" {:get (fn [r] (response 200 (telemetry/history ds (:telemetry-datasource config) (d/context! ds r) (get-in r [:path-params :id]) (:query-params r) config)))}]
   ["/api/events" {:get #(events ds %)}]
   ["/api/audit" {:get (list-handler ds audit)}]])

(defn seed-demo! [ds]
  (jdbc/with-transaction [tx ds]
    (db/execute! tx ["SELECT pg_advisory_xact_lock(734967204)"])
    (db/execute! tx ["INSERT INTO telemetry_sources(organization_id,district_id,source_id) SELECT organization_id,id,'simulator' FROM districts WHERE id=? ON CONFLICT DO NOTHING"
                     (:district-id org/demo-ids)])
    (if (db/execute-one! tx ["SELECT phase FROM bootstrap_state WHERE phase='demo-domain'"])
      {:created? false}
      (let [{:keys [user-id organization-id district-id]} org/demo-ids
            member {:user-id user-id :organization-id organization-id}
            asset-data [["00000000-0000-4000-8000-000000000101" "ПС Северная" "substation" 0 100]
                        ["00000000-0000-4000-8000-000000000102" "QF-101" "switch" 250 100]
                        ["00000000-0000-4000-8000-000000000103" "Т-1" "transformer" 500 100]
                        ["00000000-0000-4000-8000-000000000104" "Фидер 10 кВ" "line" 750 100]
                        ["00000000-0000-4000-8000-000000000105" "Жилой квартал" "consumer" 1000 100]]
            topology-id (UUID/fromString "00000000-0000-4000-8000-000000000110")
            incident-id (UUID/fromString "00000000-0000-4000-8000-000000000120")]
        (when-not (db/execute-one! tx ["SELECT id FROM organizations WHERE id=?" organization-id])
          (throw (ex-info "Demo identity must be seeded before domain" {})))
        (doseq [[id designation type] asset-data]
          (db/execute! tx ["INSERT INTO assets(id,organization_id,district_id,designation,type,parameters) VALUES (?,?,?,?,?,?)"
                           (UUID/fromString id) organization-id district-id designation type (db/jsonb {:nominal_voltage_kv 10})])
          (d/audit-event! tx member district-id "asset" (UUID/fromString id) "created" {:source "demo"}))
        (db/execute! tx ["INSERT INTO topology_versions(id,organization_id,district_id,author_id,status,nodes,edges,published_at) VALUES (?,?,?,?,'published',?,?,now())"
                         topology-id organization-id district-id user-id
                         (db/jsonb (mapv (fn [[id _ _ x y]] {:id id :x x :y y}) asset-data))
                         (db/jsonb (mapv (fn [[[a] [b]]] {:id (str a "/" b) :source a :target b}) (partition 2 1 asset-data)))])
        (db/execute! tx ["INSERT INTO incidents(id,organization_id,district_id,asset_id,title,description,priority,author_id,affected_consumers) VALUES (?,?,?,?,?,?,'high',?,120)"
                         incident-id organization-id district-id (UUID/fromString "00000000-0000-4000-8000-000000000104")
                         "Отклонение напряжения на фидере" "Демонстрационная авария. Требуется оценка оборудования и назначение работ." user-id])
        (d/audit-event! tx member district-id "incident" incident-id "created" {:source "demo"})
        (db/execute! tx ["INSERT INTO bootstrap_state(phase) VALUES ('demo-domain')"])
        {:created? true}))))
