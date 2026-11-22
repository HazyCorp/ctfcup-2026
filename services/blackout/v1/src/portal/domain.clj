(ns portal.domain
  (:require [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.organizations.members :as members]
            [portal.assets.service :as assets]
            [portal.incidents.service :as incidents]
            [portal.workorders.service :as workorders]
            [portal.workorders.planned :as planned]
            [portal.topology.service :as topology]
            [portal.switching.service :as switching]
            [portal.shifts.service :as shifts]
            [portal.telemetry.store :as telemetry]
            [portal.bootstrap.demo :as demo]))

(defn access-entity!
  [ds member owner-type id]
  ;; Attachment authorization only needs the district and, for work orders, the assignee.
  (let [sql (case owner-type
              "asset" "SELECT district_id FROM assets WHERE organization_id=? AND id=?"
              "incident" "SELECT district_id FROM incidents WHERE organization_id=? AND id=?"
              "workorder" "SELECT district_id,assignee_id FROM workorders WHERE organization_id=? AND id=?"
              (d/fail! 400 :invalid-owner "Неизвестный тип владельца вложения"))
        row (d/checked-entity! member
              (db/execute-one! ds [sql (:organization-id member) (d/uuid id)]))]
    (if (= "workorder" owner-type) (workorders/authorize-read! member row) row)))

(defn- response [status value] {:status status :body value})

(defn- list-handler [ds f] (fn [request] (response 200 {:items (f ds (d/context! ds request))})))

(defn- page-handler [ds f]
  (fn [request] (response 200 (f ds (d/context! ds request) (:query-params request)))))

(defn- create-handler
  [ds f]
  (fn [request] (response 201 (f ds (d/context! ds request) (d/body request)))))

(defn- get-handler
  [ds f]
  (fn [request] (response 200 (f ds (d/context! ds request) (get-in request [:path-params :id])))))

(defn- update-handler
  [ds f status]
  (fn [request]
    (response status
              (f ds (d/context! ds request) (get-in request [:path-params :id]) (d/body request)))))

(defn audit
  [ds member query]
  (let [[scope & districts] (org/district-scope member "a.district_id")
        restricted? (workorders/crew-only? member)
        projection
        (if restricted?
          "SELECT a.id,a.organization_id,a.district_id,a.actor_id,a.entity_type,a.entity_id,a.action,
                  a.created_at,CASE WHEN a.entity_type='incident' AND w.id IS NULL
                                    THEN a.details-'workorder_id' ELSE a.details END AS details
           FROM audit a
           LEFT JOIN files f ON a.entity_type='file' AND f.id=a.entity_id
               AND f.organization_id=a.organization_id AND f.district_id=a.district_id
           LEFT JOIN workorders w ON w.organization_id=a.organization_id
               AND w.district_id=a.district_id AND w.assignee_id=?
               AND w.id=CASE WHEN a.entity_type='workorder' THEN a.entity_id
                             WHEN f.owner_type='workorder' THEN f.owner_id
                             WHEN a.entity_type='incident' THEN (a.details->>'workorder_id')::uuid END"
          "SELECT a.* FROM audit a")
        sql (str projection " WHERE (a.organization_id=? OR a.entity_type='switching') AND " scope
                 (when restricted?
                   " AND (a.entity_type NOT IN ('workorder','file') OR w.id IS NOT NULL
                          OR f.owner_type IN ('asset','incident'))"))]
    (d/archive-page ds query 500 sql
                    (concat (when restricted? [(:user-id member)]) [(:organization-id member)] districts))))

(defn events
  [ds request]
  (d/context! ds request)
  {:status 200
   :headers {"Content-Type" "text/event-stream; charset=utf-8"
             "Cache-Control" "no-cache, no-store"
             "X-Accel-Buffering" "no"}
   :body "retry: 1000\nevent: invalidate\ndata: {}\n\n"})

(defn routes
  [ds config]
  [["/api/districts"
    {:get (list-handler ds members/districts) :post (create-handler ds members/create-district!)}]

   ["/api/members" {:get (list-handler ds members/list!) :post (create-handler ds members/create!)}]
   ["/api/members/:id" {:put (update-handler ds members/update! 200)}]

   ["/api/assets"
    {:get (page-handler ds assets/page)
     :post (create-handler ds assets/create!)}]
   ["/api/assets/export"
    {:conflicting true
     :get (fn [r] (assets/export! ds (d/context! ds r) (:query-params r)))}]
   ["/api/assets/:id"
    {:conflicting true
     :get (get-handler ds assets/get!)
     :put (update-handler ds assets/update! 200)}]

   ["/api/incidents"
    {:get (page-handler ds incidents/page) :post (create-handler ds incidents/create!)}]
   ["/api/incidents/:id"
    {:get (get-handler ds incidents/get!) :put (update-handler ds incidents/update! 200)}]

   ["/api/workorders"
    {:get (page-handler ds workorders/page) :post (create-handler ds workorders/create!)}]
   ["/api/workorders/:id" {:get (fn [r] (response 200 (workorders/get! ds (d/context! ds r) (get-in r [:path-params :id]) (:query-params r))))}]
   ["/api/workorders/:id/actions" {:post (update-handler ds workorders/action! 202)}]

   ["/api/topology"
    {:get (page-handler ds topology/page)
     :post (create-handler ds topology/create!)}]
   ["/api/topology/:id" {:get (get-handler ds topology/get!) :put (update-handler ds topology/update! 200)}]
   ["/api/topology/:id/publish" {:post (update-handler ds topology/publish! 200)}]
   ["/api/topology/:id/impact" {:post (update-handler ds topology/impact! 200)}]

   ["/api/switching"
    {:get (page-handler ds switching/page) :post (create-handler ds switching/create!)}]
   ["/api/switching/:id"
    {:get (get-handler ds switching/get!) :put (update-handler ds switching/update! 200)}]
   ["/api/switching/:id/approve" {:post (update-handler ds switching/approve! 200)}]
   ["/api/switching/:id/actions" {:post (update-handler ds switching/action! 202)}]

   ["/api/planned-outages"
    {:get (page-handler ds planned/page) :post (create-handler ds planned/create!)}]
   ["/api/planned-outages/:id" {:get (get-handler ds planned/get!)}]
   ["/api/planned-outages/:id/actions" {:post (update-handler ds planned/action! 202)}]

   ["/api/shifts" {:get (page-handler ds shifts/page) :post (create-handler ds shifts/create!)}]
   ["/api/shifts/:id" {:get (fn [r] (response 200 (shifts/get! ds (d/context! ds r) (get-in r [:path-params :id]) (:query-params r))))}]
   ["/api/shifts/:id/accept" {:post (update-handler ds shifts/accept! 200)}]

   ["/api/telemetry" {:get (page-handler ds telemetry/latest)}]
   ["/api/assets/:id/measurements"
    {:get (fn [r]
            (response 200
                      (telemetry/history ds
                                         (:telemetry-datasource config)
                                         (d/context! ds r)
                                         (get-in r [:path-params :id])
                                         (:query-params r)
                                         config)))}] ["/api/events" {:get #(events ds %)}]

   ["/api/audit" {:get (page-handler ds audit)}]])

(def seed-demo! demo/seed-demo!)
