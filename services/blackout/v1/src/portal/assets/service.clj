(ns portal.assets.service
  (:require [portal.ids :as ids]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.util UUID)))

(def asset-types #{"substation" "transformer" "bus" "line" "switch" "consumer"})

(defn validated
  [body]
  (d/validate! [:map [:designation [:string {:min 1 :max 120}]] [:type (into [:enum] asset-types)]
                [:parameters {:optional true} :map]
                [:restrictions {:optional true} [:string {:max 5000}]]]
               body)
  body)

(defn list! [ds member] (d/list-entities ds member "assets"))

(defn search!
  [ds member query]
  (if (str/blank? query)
    (list! ds member)
    (do (when (> (count query) 200) (d/fail! 400 :invalid-query "Слишком длинный поисковый запрос"))
        (d/list-entities ds
                         member
                         "assets"
                         " AND position(lower(?) in lower(designation))>0"
                         [query]))))

(defn- csv-cell
  [value]
  (let [s (str (or value ""))
        safe (if (re-find #"^[\s]*[=+@\-]" s) (str "'" s) s)]
    (str "\"" (str/replace safe "\"" "\"\"") "\"")))

(defn export!
  [ds member query]
  {:status 200
   :headers {"Content-Type" "text/csv; charset=utf-8"
             "Content-Disposition" "attachment; filename=assets.csv"
             "Cache-Control" "no-store"}
   :body (str "\uFEFF"
              (str/join "," ["id" "district_id" "designation" "type" "restrictions" "version"])
              "\r\n"
              (str/join
               "\r\n"
               (map #(str/join
                      ","
                      (map csv-cell
                           ((juxt :id :district-id :designation :type :restrictions :version) %)))
                    (search! ds member query)))
              "\r\n")})

(defn get! [ds member id] (d/entity! ds member "assets" id))

(defn create!
  [ds member body]
  (org/require-role! member d/engineering)
  (validated body)
  (db/with-transaction [tx ds]
    (let
      [district (org/require-district! tx member (:district-id body))
       row
       (db/execute-one!
        tx
        ["INSERT INTO assets(id,organization_id,district_id,designation,type,parameters,restrictions) VALUES (?,?,?,?,?,?,?) RETURNING *"
         (ids/uuid7) (:organization-id member) district (:designation body) (:type body)
         (db/jsonb (or (:parameters body) {})) (or (:restrictions body) "")])]
      (d/audit-event! tx member district "asset" (:id row) "created" {:version (:version row)})
      row)))

(defn update!
  [ds member id body]
  (org/require-role! member d/engineering)
  (validated body)
  (db/with-transaction [tx ds]
    (let [old (d/entity! tx member "assets" id true)]
      (d/require-version! old (:version body))
      (when (and (:district-id body) (not= (:district-id old) (d/uuid (:district-id body))))
        (d/fail! 400 :district-fixed "Район существующего оборудования изменять нельзя"))
      (when (and (not= (:type old) (:type body)) (not= "switch" (:type body))
                 (db/execute-one! tx
                   ["SELECT id FROM asset_reservations WHERE organization_id=? AND asset_id=?
                       AND entity_type='switching' AND active LIMIT 1" (:organization-id member) (:id old)]))
        (d/fail! 409 :equipment-conflict "Тип аппарата нельзя менять во время переключений"))
      (let
        [row
         (db/execute-one!
          tx
          ["UPDATE assets SET designation=?,type=?,parameters=?,restrictions=?,version=version+1,updated_at=now() WHERE id=? RETURNING *"
           (:designation body) (:type body) (db/jsonb (or (:parameters body) {}))
           (or (:restrictions body) "") (:id old)])]
        (d/audit-event! tx
                        member
                        (:district-id row)
                        "asset" (:id row)
                        "updated" {:version (:version row)})
        row))))
