(ns portal.logging
  (:require [portal.json :as json]
            [clojure.string :as str])
  (:import (java.time Instant)
           (io.opentelemetry.api.trace Span SpanContext TraceFlags TraceState)
           (io.opentelemetry.context Context)))

(defn traceparent
  []
  (let [context (.getSpanContext (Span/current))]
    (when (.isValid context)
      (str "00-" (.getTraceId context)
           "-" (.getSpanId context)
           "-" (.asHex (.getTraceFlags context))))))

(defn with-parent
  [parent f]
  (if (and (string? parent) (re-matches #"00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}" parent))
    (let [[_ trace span flags] (str/split parent #"-")
          context (SpanContext/createFromRemoteParent trace
                                                      span
                                                      (TraceFlags/fromHex flags 0)
                                                      (TraceState/getDefault))]
      (with-open [scope (.makeCurrent (.with (Context/current) (Span/wrap context)))] (f)))
    (f)))

(defn log!
  [fields]
  (let [span (.getSpanContext (Span/current))]
    (println (json/generate-string (merge {:timestamp (str (Instant/now))
                                           :level "INFO"
                                           :service (or (System/getenv "OTEL_SERVICE_NAME")
                                                        "portal")
                                           :event "application"
                                           :trace_id (when (.isValid span) (.getTraceId span))
                                           :request_id nil
                                           :event_id nil
                                           :actor_id nil
                                           :object_id nil
                                           :duration_ms nil
                                           :error_code nil}
                                          fields)))))
