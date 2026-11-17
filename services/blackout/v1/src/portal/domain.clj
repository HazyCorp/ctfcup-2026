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
  (case owner-type
    "asset" (assets/get! ds member id)
    "incident" (incidents/get! ds member id)
    "workorder" (workorders/get! ds member id)
    (d/fail! 400 :invalid-owner "Неизвестный тип владельца вложения")))

(defn- response [status value] {:status status :body value})

(defn- list-handler [ds f] (fn [request] (response 200 {:items (f ds (d/context! ds request))})))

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
  [ds member]
  (let [[scope & params] (org/district-scope member "district_id")]
    (db/execute! ds
                 (into [(str "SELECT * FROM audit WHERE organization_id=? AND "
                             (if (:all-districts member) "TRUE" scope)
                             " ORDER BY created_at DESC,id LIMIT 500") (:organization-id member)]
                       params))))

(defn events
  [ds request]
  (d/context! ds request)
  (let [^jakarta.servlet.http.HttpServletResponse response (:servlet-response request)]
    (.setStatus response 200)
    (.setContentType response "text/event-stream; charset=utf-8")
    (.setHeader response "Cache-Control" "no-cache, no-store")
    (.setHeader response "X-Accel-Buffering" "no")
    (try (let [output (.getOutputStream response)
               frame (.getBytes "event: invalidate\ndata: {}\n\n: heartbeat\n\n"
                                java.nio.charset.StandardCharsets/UTF_8)]
           ;; Bounded streams reconnect through the same session; membership is re-read
           ;; on every heartbeat, including revocation and district scope changes.
           ;; ServletOutputStream propagates disconnects. PrintWriter swallows
           ;; I/O errors and used to keep a request thread for the full 25 seconds.
           (dotimes [_ 25]
             (d/context! ds request)
             ;; Jetty emits a chunk's trailing CRLF with the next chunk. Keep
             ;; the SSE frame terminator before that boundary so strict HTTP
             ;; readers can deliver the first event without another heartbeat.
             (.write output frame)
             (.flush output)
             (.flushBuffer response)
             (Thread/sleep 1000)))
         (catch java.io.IOException _ nil)
         (catch clojure.lang.ExceptionInfo _ nil))
    {:status 200 :body nil}))

(defn routes
  [ds config]
  [["/api/districts"
    {:get (list-handler ds members/districts) :post (create-handler ds members/create-district!)}]

   ["/api/members" {:get (list-handler ds members/list!) :post (create-handler ds members/create!)}]
   ["/api/members/:id" {:put (update-handler ds members/update! 200)}]

   ["/api/assets"
    {:get
     (fn [r]
       (response 200 {:items (assets/search! ds (d/context! ds r) (get-in r [:query-params "q"]))}))
     :post (create-handler ds assets/create!)}]
   ["/api/assets/export"
    {:conflicting true
     :get (fn [r] (assets/export! ds (d/context! ds r) (get-in r [:query-params "q"])))}]
   ["/api/assets/:id"
    {:conflicting true
     :get (get-handler ds assets/get!)
     :put (update-handler ds assets/update! 200)}]

   ["/api/incidents"
    {:get (list-handler ds incidents/list!) :post (create-handler ds incidents/create!)}]
   ["/api/incidents/:id"
    {:get (get-handler ds incidents/get!) :put (update-handler ds incidents/update! 200)}]

   ["/api/workorders"
    {:get (list-handler ds workorders/list!) :post (create-handler ds workorders/create!)}]
   ["/api/workorders/:id" {:get (get-handler ds workorders/get!)}]
   ["/api/workorders/:id/actions" {:post (update-handler ds workorders/action! 202)}]

   ["/api/topology"
    {:get (list-handler ds topology/list!) :post (create-handler ds topology/create!)}]
   ["/api/topology/:id" {:put (update-handler ds topology/update! 200)}]
   ["/api/topology/:id/publish" {:post (update-handler ds topology/publish! 200)}]
   ["/api/topology/:id/impact" {:post (update-handler ds topology/impact! 200)}]

   ["/api/switching"
    {:get (list-handler ds switching/list!) :post (create-handler ds switching/create!)}]
   ["/api/switching/:id"
    {:get (get-handler ds switching/get!) :put (update-handler ds switching/update! 200)}]
   ["/api/switching/:id/approve" {:post (update-handler ds switching/approve! 200)}]
   ["/api/switching/:id/actions" {:post (update-handler ds switching/action! 202)}]

   ["/api/planned-outages"
    {:get (list-handler ds planned/list!) :post (create-handler ds planned/create!)}]
   ["/api/planned-outages/:id/actions" {:post (update-handler ds planned/action! 202)}]

   ["/api/shifts" {:get (list-handler ds shifts/list!) :post (create-handler ds shifts/create!)}]
   ["/api/shifts/:id/accept" {:post (update-handler ds shifts/accept! 200)}]

   ["/api/telemetry" {:get (list-handler ds telemetry/latest)}]
   ["/api/assets/:id/measurements"
    {:get (fn [r]
            (response 200
                      (telemetry/history ds
                                         (:telemetry-datasource config)
                                         (d/context! ds r)
                                         (get-in r [:path-params :id])
                                         (:query-params r)
                                         config)))}] ["/api/events" {:get #(events ds %)}]

   ["/api/audit" {:get (list-handler ds audit)}]])

(def seed-demo! demo/seed-demo!)
