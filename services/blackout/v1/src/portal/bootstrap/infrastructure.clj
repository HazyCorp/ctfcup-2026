(ns portal.bootstrap.infrastructure
  (:require [portal.json :as json]
            [clojure.java.io :as io]
            [clojure.string :as str])
  (:import
    (java.security SecureRandom)
    (java.util HexFormat)
    (java.net URI)
    (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
    (java.time Duration)))

(defn- random-hex
  [size]
  (let [b (byte-array size)]
    (.nextBytes (SecureRandom.) b)
    (.formatHex (HexFormat/of) b)))

(defn infra-dir
  [config]
  (or (:infra-secrets-dir config) (System/getenv "INFRA_SECRETS_DIR") "/run/infra-secrets"))

(defn- read! [dir filename] (str/trim (slurp (io/file dir filename))))

(defn prepare-secrets!
  [config ensure-file!]
  (let [app (:secrets-dir config)
        infra (infra-dir config)]
    (.mkdirs (io/file infra))
    (doseq [n ["temporal-password" "garage-admin-token" "garage-rpc-secret" "grafana-password"
               "nats-bootstrap-password"]]
      (ensure-file! infra n #(random-hex 32)))
    (doseq [n ["nats-outbox-password" "nats-ingest-password" "nats-simulator-password" "nats-health-password"
               "metrics-token"]]
      (ensure-file! app n #(random-hex 32)))
    (ensure-file! app "s3-cleanup-access-key" #(str "GK" (random-hex 12)))
    (ensure-file! app "s3-cleanup-secret-key" #(random-hex 32))
    (ensure-file! app "s3-access-key" #(str "GK" (random-hex 12)))
    (ensure-file! app "s3-secret-key" #(random-hex 32))
    (ensure-file! app "s3-encryption-key" #(random-hex 32))
    (ensure-file!
     infra
     "garage.toml"
     #(str
       "metadata_dir = \"/var/lib/garage/meta\"\ndata_dir = \"/var/lib/garage/data\"\ndb_engine = \"sqlite\"\n"
       "replication_factor = 1\nrpc_bind_addr = \"[::]:3901\"\nrpc_public_addr = \"garage:3901\"\n"
       "rpc_secret = \""
       (read! infra "garage-rpc-secret")
       "\"\n"
       "[s3_api]\ns3_region = \"garage\"\napi_bind_addr = \"[::]:3900\"\n"
       "[admin]\napi_bind_addr = \"[::]:3903\"\nadmin_token = \""
       (read! infra "garage-admin-token")
       "\"\n"))
    (ensure-file!
     infra
     "nats-v3.conf"
     #(str
       "server_name: portal\nport: 4222\nhttp_port: 8222\nmax_payload: 1048576\n"
       "jetstream { store_dir: /data/jetstream, max_memory_store: 64MB, max_file_store: 1GB }\n"
       "authorization { users: [\n"
       "{user: bootstrap, password: \""
       (read! infra "nats-bootstrap-password")
       "\", permissions: {publish: [\"$JS.API.>\"], subscribe: [\"_INBOX.>\"]}},\n"
       "{user: health, password: \""
       (read! app "nats-health-password")
       "\", permissions: {publish: [\"$JS.API.STREAM.NAMES\"], subscribe: [\"_INBOX.>\"]}},\n"
       "{user: outbox, password: \""
       (read! app "nats-outbox-password")
       "\", permissions: {publish: [\"events.>\",\"failed.>\",\"telemetry.>\"], subscribe: [\"_INBOX.>\"]}},\n"
       "{user: simulator, password: \""
       (read! app "nats-simulator-password")
       "\", permissions: {publish: [\"telemetry.>\"], subscribe: [\"_INBOX.>\"]}},\n"
       "{user: ingest, password: \""
       (read! app "nats-ingest-password")
       "\", permissions: {publish: [\"$JS.API.CONSUMER.INFO.TELEMETRY.telemetry-ingest\",\"$JS.API.CONSUMER.MSG.NEXT.TELEMETRY.telemetry-ingest\",\"$JS.API.STREAM.NAMES\",\"$JS.ACK.TELEMETRY.>\",\"failed.>\"], subscribe: [\"_INBOX.>\"]}}\n]}\n"))))

(defn- admin-call
  [config method operation body]
  (let [client (-> (HttpClient/newBuilder)
                   (.connectTimeout (Duration/ofSeconds 5))
                   .build)
        url (str (or (System/getenv "GARAGE_ADMIN_URL") "http://garage:3903") "/v2/" operation)
        builder (doto (HttpRequest/newBuilder (URI/create url))
                  (.timeout (Duration/ofSeconds 20))
                  (.header "Authorization"
                           (str "Bearer " (read! (infra-dir config) "garage-admin-token")))
                  (.header "Content-Type" "application/json"))
        request (.build (.method builder
                                 method
                                 (if body
                                   (HttpRequest$BodyPublishers/ofString (json/generate-string body))
                                   (HttpRequest$BodyPublishers/noBody))))
        result (.send client request (HttpResponse$BodyHandlers/ofString))]
    (when-not (<= 200 (.statusCode result) 299)
      (throw (ex-info
              "Garage administrative operation failed"
              {:code :garage-bootstrap-failed :operation operation :status (.statusCode result)})))
    (json/parse-string (.body result) true)))

(defn garage!
  [config]
  (let [layout (admin-call config "GET" "GetClusterLayout" nil)]
    (when (empty? (:roles layout))
      (let [node (first (:nodes (admin-call config "GET" "GetClusterStatus" nil)))]
        (when-not node (throw (ex-info "Garage has no connected node" {:code :garage-no-node})))
        (admin-call config
                    "POST"
                    "UpdateClusterLayout"
                    {:roles
                     [{:id (:id node) :zone "local" :capacity 10737418240 :tags ["portal"]}]})
        (admin-call config "POST" "ApplyClusterLayout" {:version (inc (:version layout))}))))
  (let [buckets (admin-call config "GET" "ListBuckets" nil)
        bucket (or (some #(when (some #{"portal-attachments"} (:globalAliases %)) %) buckets)
                   (admin-call config "POST" "CreateBucket" {:globalAlias "portal-attachments"}))
        keys (set (map :id (admin-call config "GET" "ListKeys" nil)))]
    (doseq [[prefix name read?] [["s3" "portal-attachments" true]
                                 ["s3-cleanup" "portal-attachment-cleanup" false]]]
      (let [stored-key (read! (:secrets-dir config) (str prefix "-access-key"))
            access-key (if (= 34 (count stored-key)) (subs stored-key 0 26) stored-key)]
        (when-not (contains? keys access-key)
          (admin-call config "POST" "ImportKey"
                      {:accessKeyId access-key
                       :secretAccessKey (read! (:secrets-dir config) (str prefix "-secret-key"))
                       :name name}))
        (admin-call config "POST" "AllowBucketKey"
                    {:bucketId (:id bucket) :accessKeyId access-key
                     :permissions {:read read? :write true :owner false}})))
    (admin-call config
                "POST"
                (str "UpdateBucket?id=" (:id bucket))
                {:quotas {:maxSize 8589934592 :maxObjects 100000}})
    {:garage "ready"}))
