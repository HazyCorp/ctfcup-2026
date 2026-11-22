(ns portal.assets.service
  (:require [portal.ids :as ids]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [portal.json :as json]
            [portal.db :as db]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (java.math BigDecimal)
           (java.nio.charset StandardCharsets)
           (org.postgresql.util PSQLException)))

(def asset-types #{"substation" "transformer" "bus" "line" "switch" "consumer"})

(defn validated
  [body]
  (d/validate! [:map [:designation [:string {:min 1 :max 120}]] [:type (into [:enum] asset-types)]
                [:parameters {:optional true} :map]
                [:restrictions {:optional true} [:string {:max 5000}]]]
               body)
  body)

(defn- decimal-expansion [^BigDecimal number]
  ;; jsonb writes decimals in plain notation and supports 16383 fractional
  ;; digits. Count their characters without materializing the expanded value.
  (let [scale (long (.scale number))
        digits (if (zero? (.signum number)) 1 (max 1 (- (.precision number) scale)))
        plain-length (+ digits (if (pos? scale) (inc scale) 0) (if (neg? (.signum number)) 1 0))]
    (when (or (> scale 16383) (> digits 131072))
      (d/fail! 400 :invalid-input "Число в параметрах оборудования вне диапазона JSONB"))
    (max 0 (- plain-length (count (.toString number))))))

(defn- check-parameters! [parameters]
  (let [compact-size (alength (.getBytes (json/generate-string parameters) StandardCharsets/UTF_8))
        size (reduce (fn [size value]
                       (let [size (if (instance? BigDecimal value) (+ size (decimal-expansion value)) size)]
                         (if (> size 65536) (reduced size) size)))
                     compact-size
                     (tree-seq coll? #(if (map? %) (vals %) %) parameters))]
    (when (> size 65536)
      (d/fail! 400 :parameters-too-large "Параметры оборудования превышают 64 КиБ"))))

(defn- expand-parameters
  [parameters]
  (walk/postwalk
   (fn [value]
     (if (string? value)
       (try (let [parsed (read-string value)]
              (if (or (number? parsed) (string? parsed) (boolean? parsed)
                      (nil? parsed) (map? parsed) (vector? parsed))
                parsed
                value))
            (catch Exception _ value))
       value))
   parameters))

(defn- write-asset! [tx statement]
  (try (db/execute-one! tx statement)
       (catch PSQLException e
         ;; PostgreSQL also rejects JSON strings it cannot represent (such as
         ;; U+0000) and extreme numeric exponents while casting to jsonb.
         (if (contains? #{"22003" "22P02" "22P05"} (.getSQLState e))
           (d/fail! 400 :invalid-input "Параметры оборудования невозможно сохранить в JSONB")
           (throw e)))))

(defn- asset-page [ds member query columns max-size]
  (let [term (get query "q" "")]
    (when-not (and (string? term) (<= (count term) 200))
      (d/fail! 400 :invalid-query "Слишком длинный поисковый запрос"))
    (if (seq term)
      {:items
       (db/execute! ds
         [(str "SELECT " columns " FROM assets"
               " WHERE position(lower(?) in lower(designation))>0"
               " OR position(lower(?) in lower(id::text))>0"
               " OR replace(lower(id::text),'-','') = replace(lower(?),'-','')"
               " ORDER BY created_at DESC,id LIMIT ?")
          term term term max-size])}
      (d/entity-page ds member "assets" query nil
        {:columns columns :max-size max-size}))))

(defn page [ds member query]
  (asset-page ds member query "id,organization_id,district_id,designation,type,version,created_at,updated_at" 500))

(defn- csv-cell
  [value]
  (let [s (str (or value ""))
        safe (if (re-find #"^[\s]*[=+@\-]" s) (str "'" s) s)]
    (str "\"" (str/replace safe "\"" "\"\"") "\"")))

(defn export!
  [ds member query]
  (let [{:keys [items next-cursor]} (asset-page ds member query
                                      "id,district_id,designation,type,restrictions,version,created_at" 64)
        paged? (or next-cursor (get query "cursor"))]
    {:status 200
     :headers (cond-> {"Content-Type" "text/csv; charset=utf-8"
                       "Content-Disposition" (if paged? "attachment; filename=assets-page.csv"
                                                        "attachment; filename=assets.csv")
                       "Cache-Control" "no-store"}
                next-cursor (assoc "X-Next-Cursor" next-cursor))
     :body (str "\uFEFFid,district_id,designation,type,restrictions,version\r\n"
                (apply str (for [row items]
                             (str (str/join "," (map csv-cell ((juxt :id :district-id :designation
                                                                     :type :restrictions :version) row)))
                                  "\r\n"))))}))

(defn get! [ds member id] (d/entity! ds member "assets" id))

(defn create!
  [ds member body]
  (org/require-role! member d/engineering)
  (validated body)
  (check-parameters! (get body :parameters {}))
  (db/with-transaction [tx ds]
    (let
      [district (org/require-district! tx member (:district-id body))
       row
       (write-asset!
        tx
        ["INSERT INTO assets(id,organization_id,district_id,designation,type,parameters,restrictions) VALUES (?,?,?,?,?,?,?) RETURNING *"
         (ids/uuid7) (:organization-id member) district (:designation body) (:type body)
         (db/jsonb (expand-parameters (or (:parameters body) {}))) (or (:restrictions body) "")])]
      (d/audit-event! tx member district "asset" (:id row) "created" {:version (:version row)})
      row)))

(defn- update-parameters [old body]
  (if (contains? body :voltage-kv)
    (do
      (when (or (contains? body :parameters) (not (number? (:voltage-kv body))))
        (d/fail! 400 :invalid-input "Передайте либо parameters, либо числовое voltage_kv"))
      (assoc body :parameters (assoc (:parameters old) "voltage_kv" (:voltage-kv body))))
    body))

(defn update!
  [ds member id body]
  (org/require-role! member d/engineering)
  (db/with-transaction [tx ds]
    (let [old (d/entity! tx member "assets" id true)
          _ (d/require-version! old (:version body))
          body (merge (select-keys old [:designation :type :restrictions]) (update-parameters old body))
          changed-parameters? (and (contains? body :parameters) (not= (:parameters old) (:parameters body)))]
      (validated body)
      (when changed-parameters?
        (check-parameters! (:parameters body)))
      (when (and (:district-id body) (not= (:district-id old) (d/uuid (:district-id body))))
        (d/fail! 400 :district-fixed "Район существующего оборудования изменять нельзя"))
      (when (and (not= (:type old) (:type body)) (not= "switch" (:type body))
                 (db/execute-one! tx
                   ["SELECT id FROM asset_reservations WHERE organization_id=? AND asset_id=?
                       AND entity_type='switching' AND active LIMIT 1" (:organization-id member) (:id old)]))
        (d/fail! 409 :equipment-conflict "Тип аппарата нельзя менять во время переключений"))
      (let
        [row
         (write-asset!
          tx
          ["UPDATE assets SET designation=?,type=?,parameters=coalesce(?,parameters),restrictions=?,version=version+1,updated_at=now() WHERE id=? RETURNING *"
           (:designation body) (:type body) (when changed-parameters? (db/jsonb (expand-parameters (:parameters body))))
           (or (:restrictions body) "") (:id old)])]
        (d/audit-event! tx
                        member
                        (:district-id row)
                        "asset" (:id row)
                        "updated" {:version (:version row)})
        row))))
