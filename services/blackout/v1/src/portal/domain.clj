(ns portal.domain
  (:require [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org]
            [portal.organizations.members :as members]
            [portal.assets.service :as assets]
            [portal.incidents.service :as incidents]
            [portal.shifts.service :as shifts]
            [portal.bootstrap.demo :as demo]))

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
        sql (str "SELECT a.* FROM audit a WHERE a.organization_id=? AND " scope)]
    (d/archive-page ds query 500 sql
                    (concat [(:organization-id member)] districts))))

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

   ["/api/shifts" {:get (page-handler ds shifts/page) :post (create-handler ds shifts/create!)}]
   ["/api/shifts/:id" {:get (fn [r] (response 200 (shifts/get! ds (d/context! ds r) (get-in r [:path-params :id]) (:query-params r))))}]
   ["/api/shifts/:id/accept" {:post (update-handler ds shifts/accept! 200)}]

   ["/api/audit" {:get (page-handler ds audit)}]])

(def seed-demo! demo/seed-demo!)
