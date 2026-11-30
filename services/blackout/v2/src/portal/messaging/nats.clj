(ns portal.messaging.nats
  (:require [portal.json :as json]
            [clojure.java.io :as io]
            [clojure.string :as str])
  (:import (io.nats.client Connection Nats Options$Builder PublishOptions PullSubscribeOptions)
           (io.nats.client.api StreamConfiguration
                               StorageType
                               DiscardPolicy
                               ConsumerConfiguration
                               AckPolicy
                               DeliverPolicy
                               ReplayPolicy)
           (java.time Duration)))

(defn connect
  [config role]
  (let [dir (if (= role "bootstrap")
              (or (:infra-secrets-dir config) (System/getenv "INFRA_SECRETS_DIR") "/run/infra-secrets")
              (:secrets-dir config))
        password (str/trim (slurp (io/file dir (str "nats-" role "-password"))))]
    (Nats/connect (-> (Options$Builder.)
                      (.server (:nats-url config))
                      (.userInfo (.toCharArray role) (.toCharArray password))
                      (.connectionTimeout (Duration/ofSeconds 5))
                      (.reconnectWait (Duration/ofSeconds 1))
                      (.maxReconnects -1)
                      (.maxMessagesInOutgoingQueue 1024)
                      (.build)))))

(defn connection!
  [state config role]
  (or @state
      (locking state
        (or @state (let [connection (connect config role)]
                     (reset! state connection)
                     connection)))))

(defn publish!
  [^Connection connection ^String subject id payload]
  (.publish (.jetStream connection)
            subject
            (.getBytes (json/generate-string payload) "UTF-8")
            (-> (PublishOptions/builder)
                (.messageId (str id))
                .build)))

(defn publish-batch!
  "Submit a bounded batch before waiting for individual JetStream ACKs."
  [^Connection connection rows]
  (let [stream (.jetStream connection)
        pending (mapv (fn [row]
                        (try
                          (.publishAsync stream
                                         ^String (:subject row)
                                         (.getBytes (json/generate-string (:payload row)) "UTF-8")
                                         (-> (PublishOptions/builder)
                                             (.messageId (str (:id row)))
                                             (.build)))
                          (catch Exception _ nil)))
                      rows)
        deadline (+ (System/nanoTime) 5000000000)]
    (mapv (fn [future]
            (try
              (boolean (and future (.get ^java.util.concurrent.CompletableFuture future
                                        (max 0 (- deadline (System/nanoTime)))
                                        java.util.concurrent.TimeUnit/NANOSECONDS)))
              (catch Exception _ false)))
          pending)))

(defn bootstrap!
  [config]
  (with-open [connection (connect config "bootstrap")]
    (let [management (.jetStreamManagement connection)]
      (doseq [[name subject bytes age discard]
              [["TELEMETRY" "telemetry.>" 536870912 604800 DiscardPolicy/Old]
               ;; Domain notifications are a bounded replay window. Immutable
               ;; audit and durable delivery state remain in PostgreSQL; a full
               ;; broker window must not reject every subsequent notification.
               ["DOMAIN_EVENTS" "events.>" 268435456 604800 DiscardPolicy/Old]
               ["FAILED_MESSAGES" "failed.>" 134217728 2592000 DiscardPolicy/New]]]
        (if (some #{name} (.getStreamNames management))
          (let [old (.getConfiguration (.getStreamInfo management name))
                size (.getMaximumMessageSize old)]
            (when-not (= StorageType/File (.getStorageType old))
              (throw (ex-info "Portal stream requires durable file storage" {:stream name})))
            ;; Keep deployment storage/retention settings and the existing backlog.
            ;; Reconcile only the subject boundary, wire limit and required discard policy.
            (when (or (not= [subject] (vec (.getSubjects old)))
                      (not= discard (.getDiscardPolicy old))
                      (not (<= 1 size 1048576)))
              (.updateStream management
                (-> (StreamConfiguration/builder old)
                    (.subjects (into-array String [subject]))
                    (.discardPolicy discard)
                    (.maxMsgSize (if (<= 1 size 1048576) size 1048576))
                    .build))))
          (.addStream management
            (-> (StreamConfiguration/builder)
                (.name name) (.subjects (into-array String [subject])) (.storageType StorageType/File)
                (.replicas 1) (.maxBytes (long bytes)) (.maxAge (Duration/ofSeconds age))
                (.maxMsgSize 1048576) (.discardPolicy discard) (.duplicateWindow (Duration/ofMinutes 10))
                .build))))
      (let [stream "TELEMETRY" durable "telemetry-ingest"]
        (if (some #{durable} (.getConsumerNames management stream))
          (let [old (.getConsumerConfiguration (.getConsumerInfo management stream durable))]
            (when-not (and (= AckPolicy/Explicit (.getAckPolicy old)) (nil? (.getDeliverSubject old)))
              (throw (ex-info "Telemetry consumer requires explicit pull acknowledgements" {:consumer durable})))
            (when (or (not= ["telemetry.>"] (vec (.getFilterSubjects old))) (not= -1 (.getMaxDeliver old)))
              (.updateConsumer management stream
                (-> (ConsumerConfiguration/builder old) (.filterSubject "telemetry.>") (.maxDeliver -1) .build))))
          (.createConsumer management stream
            (-> (ConsumerConfiguration/builder)
                (.durable durable) (.filterSubject "telemetry.>") (.ackPolicy AckPolicy/Explicit)
                (.deliverPolicy DeliverPolicy/All) (.replayPolicy ReplayPolicy/Instant)
                (.ackWait (Duration/ofSeconds 30)) (.maxAckPending 256) (.maxDeliver -1) (.maxPullWaiting 8)
                .build)))))
    {:nats "ready"}))

(defn telemetry-subscription
  [connection]
  (.subscribe (.jetStream connection)
              "telemetry.>"
              (PullSubscribeOptions/bind "TELEMETRY" "telemetry-ingest")))
