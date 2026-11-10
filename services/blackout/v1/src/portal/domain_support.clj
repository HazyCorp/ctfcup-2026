(ns portal.domain-support
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [malli.core :as m]
            [portal.db :as db]
            [portal.logging :as log]
            [portal.organizations.service :as org])
  (:import (java.util UUID)
           (java.time Instant)
           (java.sql Timestamp)
           (java.security MessageDigest)))

(def uuid org/uuid)
(def fail! org/fail!)
(def operations #{"dispatcher" "senior_dispatcher"})
(def engineering #{"engineer"})
(defn validate! [schema data]
  (when-not (m/validate schema data) (fail! 400 :invalid-input "Проверьте обязательные поля и их формат")) data)
(defn body [request]
  (walk/postwalk (fn [v] (if (map? v) (into {} (map (fn [[k x]] [(if (keyword? k) (keyword (str/replace (name k) "_" "-")) k) x])) v) v))
                 (:body-params request)))
(defn context! [ds request]
  (when-not (get-in request [:identity :id]) (fail! 401 :unauthorized "Войдите в систему"))
  (org/require-membership! ds (get-in request [:identity :id]) (get-in request [:headers "x-organization-id"])))
(defn text! [v field max-length]
  (when-not (and (string? v) (<= 1 (count (str/trim v)) max-length))
    (fail! 400 :invalid-input (str "Некорректное поле: " field))) (str/trim v))
(defn optional-text [v max-length]
  (if (nil? v) "" (if (and (string? v) (<= (count v) max-length)) v (fail! 400 :invalid-input "Текст превышает допустимую длину"))))
(defn instant! [value]
  (if (instance? Instant value) value
      (try (Instant/parse value) (catch Exception _ (fail! 400 :invalid-date "Укажите дату в формате ISO 8601")))))
(defn timestamp [v] (when v (Timestamp/from (instant! v))))
(defn schedule! [{:keys [scheduled-start scheduled-end]}]
  (let [start (if scheduled-start (instant! scheduled-start) (Instant/now))
        end (if scheduled-end (instant! scheduled-end) (.plusSeconds start 86400))]
    (when-not (.isAfter end start) (fail! 400 :invalid-schedule "Окончание должно быть позже начала"))
    [(Timestamp/from start) (Timestamp/from end)]))
(defn require-version! [row version]
  (when-not (and (integer? version) (= (:version row) version))
    (fail! 409 :version-conflict "Документ изменился. Обновите страницу и повторите действие")))
(defn entity! [ds member table id & [lock?]]
  ;; Table names are constants, but each service passes its own so the audit trail knows the source.
  (let [row (db/execute-one! ds [(str "SELECT * FROM " table " WHERE organization_id=? AND id=?" (when lock? " FOR UPDATE"))
                                 (:organization-id member) (uuid id)])]
    (when-not row (fail! 404 :not-found "Объект не найден"))
    (when (:district-id row) (org/require-district! ds member (:district-id row)))
    row))
(defn list-entities [ds member table & [extra-sql extra-params]]
  (let [[scope & params] (org/district-scope member "district_id")]
    (db/execute! ds (into [(str "SELECT * FROM " table " WHERE organization_id=? AND " scope
                                 (or extra-sql "") " ORDER BY created_at DESC,id LIMIT 500") (:organization-id member)]
                          (concat params extra-params)))))
(defn audit-event!
  [tx member district-id entity-type entity-id action details]
  (let [event-id (UUID/randomUUID) oid (:organization-id member)]
    (db/execute! tx ["INSERT INTO audit(id,organization_id,district_id,actor_id,entity_type,entity_id,action,details) VALUES (?,?,?,?,?,?,?,?)"
                     event-id oid district-id (:user-id member) entity-type entity-id action (db/jsonb details)])
    (db/execute! tx ["INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload) VALUES (?,?,?,'nats',?,?)"
                     event-id oid district-id (str "events." oid "." (or district-id "all") "." entity-type "." action)
                     (db/jsonb {:event_id (str event-id) :organization_id (str oid) :district_id (some-> district-id str)
                                :entity_type entity-type :entity_id (str entity-id) :action action :traceparent (log/traceparent)})])
    event-id))
(defn temporal! [tx member district-id subject payload]
  (let [event-id (UUID/randomUUID)]
    (db/execute! tx ["INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload) VALUES (?,?,?,'temporal',?,?)"
                     event-id (:organization-id member) district-id subject (db/jsonb (assoc payload :traceparent (log/traceparent)))]) event-id))
(defn require-person! [tx member district-id user-id role]
  (let [person (org/require-membership! tx user-id (:organization-id member))]
    (when role (org/require-role! person #{role}))
    (org/require-district! tx person district-id)
    (:user-id person)))
(defn reserve-assets!
  "Serialize reservations on asset rows in UUID order, then reject overlaps.
   Callers may skip this when they already hold the asset lock."
  [tx member district-id asset-ids entity-type entity-id starts-at ends-at]
  (let [ids (sort (set (map uuid asset-ids)))]
    (when (empty? ids) (fail! 400 :assets-required "Выберите оборудование"))
    (doseq [id ids]
      (let [asset (entity! tx member "assets" id true)]
        (when-not (= district-id (:district-id asset)) (fail! 400 :district-mismatch "Оборудование относится к другому району")))
      (when (db/execute-one! tx ["SELECT id FROM asset_reservations WHERE organization_id=? AND asset_id=? AND active AND starts_at<? AND (ends_at>? OR ends_at<now()) AND NOT(entity_type=? AND entity_id=?) LIMIT 1"
                                (:organization-id member) id ends-at starts-at entity-type entity-id])
        (fail! 409 :equipment-conflict "Оборудование уже занято другой работой или переключением")))
    (doseq [id ids]
      (db/execute! tx ["INSERT INTO asset_reservations(id,organization_id,asset_id,entity_type,entity_id,starts_at,ends_at) VALUES (?,?,?,?,?,?,?)"
                       (UUID/randomUUID) (:organization-id member) id entity-type entity-id starts-at ends-at]))
    (vec ids)))
(defn release-assets! [tx entity-type entity-id]
  (db/execute! tx ["UPDATE asset_reservations SET active=false WHERE entity_type=? AND entity_id=?" entity-type entity-id]))
(defn request-hash [body]
  (.formatHex (java.util.HexFormat/of)
              (.digest (MessageDigest/getInstance "SHA-256")
                       (.getBytes (pr-str (into (sorted-map) body)) "UTF-8"))))
(defn existing-command! [tx member entity-type entity-id command-id request-hash]
  (when-let [row (db/execute-one! tx ["SELECT * FROM workflow_commands WHERE id=?" command-id])]
    (when-not (and (= (:organization-id member) (:organization-id row))
                   (= (:user-id member) (:actor-id row)) (= entity-type (:entity-type row))
                   (= entity-id (:entity-id row)) (= request-hash (:request-hash row)))
      (fail! 409 :command-conflict "Идентификатор команды уже использован")) row))
