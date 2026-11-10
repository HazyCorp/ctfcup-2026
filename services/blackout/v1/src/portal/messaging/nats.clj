(ns portal.messaging.nats
  (:require [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.string :as str])
  (:import (io.nats.client Nats Options$Builder PublishOptions PullSubscribeOptions)
           (io.nats.client.api StreamConfiguration StorageType DiscardPolicy ConsumerConfiguration AckPolicy DeliverPolicy ReplayPolicy)
           (java.time Duration)))

(defn connect [config role]
  (let [dir (if (= role "bootstrap")
              (or (System/getenv "INFRA_SECRETS_DIR") "/run/infra-secrets") (:secrets-dir config))
        password (str/trim (slurp (io/file dir (str "nats-" role "-password"))))]
    (Nats/connect (-> (Options$Builder.)
                      (.server (:nats-url config))
                      (.userInfo (.toCharArray role) (.toCharArray password))
                      (.connectionTimeout (Duration/ofSeconds 5))
                      (.reconnectWait (Duration/ofSeconds 1))
                      (.maxReconnects -1)
                      (.maxMessagesInOutgoingQueue 1024)
                      (.build)))))

(defn publish! [connection subject id payload]
  (.publish (.jetStream connection) subject (.getBytes (json/generate-string payload) "UTF-8")
            (-> (PublishOptions/builder) (.messageId (str id)) .build)))

(defn bootstrap! [config]
  (with-open [connection (connect config "bootstrap")]
    (let [management (.jetStreamManagement connection)]
      (doseq [[name subject bytes age discard]
              [["TELEMETRY" "telemetry.>" 536870912 604800 DiscardPolicy/Old]
               ["DOMAIN_EVENTS" "events.>" 268435456 604800 DiscardPolicy/New]
               ["FAILED_MESSAGES" "failed.>" 134217728 2592000 DiscardPolicy/New]]]
        (let [configuration (-> (StreamConfiguration/builder) (.name name)
                                (.subjects (into-array String [subject]))
                                (.storageType StorageType/File) (.replicas 1)
                                (.maxBytes (long bytes)) (.maxAge (Duration/ofSeconds age))
                                (.maxMsgSize 1048576) (.discardPolicy discard)
                                (.duplicateWindow (Duration/ofMinutes 10)) .build)]
          (if (some #{name} (.getStreamNames management))
            (.updateStream management configuration)
            (.addStream management configuration))))
      (.addOrUpdateConsumer management "TELEMETRY"
        (-> (ConsumerConfiguration/builder)
            (.durable "telemetry-ingest") (.filterSubject "telemetry.>")
            (.ackPolicy AckPolicy/Explicit) (.deliverPolicy DeliverPolicy/All)
            (.replayPolicy ReplayPolicy/Instant)
            (.ackWait (Duration/ofSeconds 30)) (.maxAckPending 256)
            (.maxDeliver -1) (.maxPullWaiting 8) .build)))
    {:nats "ready"}))

(defn telemetry-subscription [connection]
  (.subscribe (.jetStream connection) "telemetry.>"
              (PullSubscribeOptions/bind "TELEMETRY" "telemetry-ingest")))
