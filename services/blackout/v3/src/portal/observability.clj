(ns portal.observability
  (:require [portal.json :as json]
            [clojure.string :as str]
            [portal.config :as config]
            [portal.db :as db])
  (:import (java.lang.management ManagementFactory)
           (java.security MessageDigest)
           (java.net URI)
           (java.net.http HttpClient HttpRequest HttpResponse$BodyHandlers)
           (java.time Duration Instant)
           (java.util.concurrent.locks StampedLock)
           (java.util.concurrent.atomic LongAdder DoubleAdder AtomicLongArray)))

(def histogram-bounds [0.01 0.05 0.1 0.25 0.5 1.0 2.5 5.0])

(defn request-counters []
  {:lock (StampedLock.) :count (LongAdder.) :errors (LongAdder.) :seconds (DoubleAdder.)
   :statuses (AtomicLongArray. 600) :delivery-errors (LongAdder.)
   :buckets (mapv (fn [_] (LongAdder.)) histogram-bounds)})

(defonce requests (request-counters))

(defn track!
  ([status duration-ms] (track! requests status duration-ms))
  ([counters status duration-ms] (track! counters status duration-ms false))
  ([counters status duration-ms delivery-error?]
   (let [seconds (/ (double duration-ms) 1000.0)
         ^StampedLock lock (:lock counters)
         stamp (.readLock lock)]
     ;; Completions run concurrently. Only a metrics snapshot needs exclusive access.
     (try
       (.increment ^LongAdder (:count counters))
       (when (<= 0 status 599) (.incrementAndGet ^AtomicLongArray (:statuses counters) status))
       (when delivery-error? (.increment ^LongAdder (:delivery-errors counters)))
       (when (or delivery-error? (>= status 500)) (.increment ^LongAdder (:errors counters)))
       (.add ^DoubleAdder (:seconds counters) seconds)
       (loop [i 0]
         (when (< i (count histogram-bounds))
           (if (<= seconds (double (nth histogram-bounds i)))
             (.increment ^LongAdder (nth (:buckets counters) i))
             (recur (inc i)))))
       (finally (.unlockRead lock stamp))))
   nil))

(defn request-snapshot [counters]
  (let [^StampedLock lock (:lock counters)
        stamp (.writeLock lock)]
    (try
      {:count (.sum ^LongAdder (:count counters))
       :errors (.sum ^LongAdder (:errors counters))
       :delivery-errors (.sum ^LongAdder (:delivery-errors counters))
       :statuses (into {} (for [status (range 600)
                                :let [n (.get ^AtomicLongArray (:statuses counters) status)]
                                :when (pos? n)] [status n]))
       :seconds (.sum ^DoubleAdder (:seconds counters))
       :buckets (zipmap histogram-bounds
                        (reductions + (map #(.sum ^LongAdder %) (:buckets counters))))}
      (finally (.unlockWrite lock stamp)))))

(defn- metric [name value] (str name " " (or value 0) "\n"))

(defn- nats-metrics
  []
  (try (let [client (-> (HttpClient/newBuilder)
                        (.connectTimeout (Duration/ofSeconds 1))
                        .build)
             request (-> (HttpRequest/newBuilder
                          (URI/create
                           "http://nats:8222/jsz?accounts=true&streams=true&consumers=true"))
                         (.timeout (Duration/ofSeconds 2))
                         .GET
                         .build)
             data (json/parse-string (.body
                                      (.send client request (HttpResponse$BodyHandlers/ofString)))
                                     true)
             streams (mapcat :stream_detail (:account_details data))]
         (str (metric "portal_nats_up" 1)
              (metric "portal_nats_storage_bytes" (:storage data))
              (apply
               str
               (for [stream streams
                     :when (contains? #{"TELEMETRY" "DOMAIN_EVENTS" "FAILED_MESSAGES"}
                                      (:name stream))]
                 (str (metric (str "portal_nats_stream_messages{stream=\"" (:name stream) "\"}")
                              (get-in stream [:state :messages]))
                      (apply str
                             (for [c (:consumer_detail stream)]
                               (str (metric "portal_nats_consumer_pending" (:num_pending c))
                                    (metric "portal_nats_consumer_ack_pending" (:num_ack_pending c))
                                    (metric "portal_nats_consumer_redelivered"
                                            (:num_redelivered c))))))))))
       (catch Exception _ (metric "portal_nats_up" 0))))

(defn exposition
  [ds cfg]
  (let
    [memory (.getHeapMemoryUsage (ManagementFactory/getMemoryMXBean))
     threads (ManagementFactory/getThreadMXBean)
     outbox
     (db/execute-one!
      ds
      ["SELECT count(*) AS pending,coalesce(extract(epoch FROM now()-min(created_at)),0) AS age
         FROM (SELECT created_at FROM outbox WHERE delivered_at IS NULL
               UNION ALL SELECT a.created_at FROM audit_deliveries d JOIN audit a ON a.id=d.id
                 WHERE d.delivered_at IS NULL) pending"])
     telemetry
     (db/execute-one!
      ds
      ["SELECT count(*) FILTER(WHERE received_at<now()-interval '30 seconds') AS stale,count(*) AS sources FROM telemetry_current"])
     failed (db/execute-one!
             ds
             ["SELECT count(*) AS count FROM failed_messages WHERE replayed_at IS NULL"])
     files
     (db/execute-one!
      ds
      ["SELECT count(*) FILTER(WHERE status='failed') AS failed,sum(size_bytes) FILTER(WHERE status='ready') AS bytes FROM files"])
     database (db/execute-one! ds ["SELECT pg_database_size(current_database()) AS bytes"])
     history (when-let [history-ds (:telemetry-datasource cfg)]
               (try (db/execute-one! history-ds
                                     ["SELECT pg_database_size(current_database()) AS bytes"])
                    (catch Exception _ nil)))
     {:keys [count errors seconds buckets statuses delivery-errors]} (request-snapshot requests)]
    (str (metric "portal_up" 1)
         (metric "portal_http_requests_total" count)
         (metric "portal_http_errors_total" errors)
         (metric "portal_http_delivery_errors_total" delivery-errors)
         (apply str (for [[status n] (sort-by key statuses)]
                      (metric (str "portal_http_responses_total{status=\"" status "\"}") n)))
         (metric "portal_http_duration_seconds_sum" seconds)
         (metric "portal_http_duration_seconds_count" count)
         (apply str
                (for [[bound n] (sort-by key buckets)]
                  (metric (str "portal_http_duration_seconds_bucket{le=\"" bound "\"}") n)))
         (metric "portal_http_duration_seconds_bucket{le=\"+Inf\"}" count)
         (metric "portal_jvm_heap_used_bytes" (.getUsed memory))
         (metric "portal_jvm_heap_max_bytes" (.getMax memory))
         (metric "portal_jvm_threads" (.getThreadCount threads))
         (metric "portal_jvm_gc_seconds"
                 (/ (reduce +
                            (map #(max 0 (.getCollectionTime %))
                                 (ManagementFactory/getGarbageCollectorMXBeans)))
                    1000.0))
         (metric "portal_db_pool_active" (.getActiveConnections (.getHikariPoolMXBean ds)))
         (metric "portal_db_pool_waiting" (.getThreadsAwaitingConnection (.getHikariPoolMXBean ds)))
         (metric "portal_outbox_pending" (:pending outbox))
         (metric "portal_outbox_oldest_seconds" (:age outbox))
         (metric "portal_telemetry_stale" (:stale telemetry))
         (metric "portal_telemetry_sources" (:sources telemetry))
         (metric "portal_failed_messages" (:count failed))
         (metric "portal_files_failed" (:failed files))
         (metric "portal_files_bytes" (:bytes files))
         (metric "portal_database_bytes" (:bytes database))
         (metric "portal_history_database_up" (if history 1 0))
         (metric "portal_history_database_bytes" (or (:bytes history) "NaN"))
         (metric "portal_filesystem_available_bytes"
                 (.getUsableSpace (java.nio.file.Files/getFileStore
                                   (java.nio.file.Path/of "/app" (make-array String 0)))))
         (nats-metrics))))

(defn routes
  [ds cfg]
  [["/internal/metrics"
    {:get
     (fn [request]
       (let [expected (str "Bearer " (config/secret (:secrets-dir cfg) "metrics-token"))
             actual (get-in request [:headers "authorization"] "")]
         (if (and (not= expected "Bearer ")
                  (MessageDigest/isEqual (.getBytes expected "UTF-8") (.getBytes actual "UTF-8")))
           {:status 200
            :headers {"Content-Type" "text/plain; version=0.0.4"}
            :body (exposition ds cfg)}
           {:status 401
            :body {:error {:code "unauthorized" :message "Требуется доступ к метрикам"}}})))}]])
