(ns portal.health
  (:require [portal.db :as db]))

(def refresh-ms 5000)
(def max-age-ns (* 30 1000 1000 1000))
(def unavailable (zipmap [:postgres :seed] (repeat false)))

(defn refresh!
  "Only the runtime initialization/monitor thread performs network probes."
  [ds config]
  (let [cache (:readiness config)
        {:keys [at closed?]} @cache]
    (when (and (not closed?) (or (nil? at) (>= (- (System/nanoTime) at) (* 1000000 refresh-ms))))
      (let [dependencies
            (try
              {:postgres (db/healthy? ds)
               :seed (try (boolean (db/execute-one!
                                    ds ["SELECT phase FROM bootstrap_state WHERE phase='seed-ready'"]))
                          (catch Exception _ false))}
              (catch Exception _ unavailable))]
        (swap! cache assoc :at (System/nanoTime) :dependencies dependencies)))))

(defn check
  [_ds config]
  (let [{:keys [dependencies at]} @(:readiness config)
        dependencies (if (and at (< (- (System/nanoTime) at) max-age-ns)) dependencies unavailable)
        ready? (every? true? (vals dependencies))]
    {:status (if ready? 200 503)
     :body {:status (if ready? "ready" "degraded")
            :dependencies
            (into {} (map (fn [[k ok]] [k (if ok "ready" "unavailable")])) dependencies)}}))
