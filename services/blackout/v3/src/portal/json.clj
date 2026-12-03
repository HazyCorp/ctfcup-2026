(ns portal.json
  "Eager JSON at bounded service boundaries, with Jackson buffers returned to its pool."
  (:require [cheshire.factory :as factory]
            [cheshire.generate :as generate]
            [cheshire.parse :as parse])
  (:import [com.fasterxml.jackson.core JsonFactory JsonGenerator]
           [java.io StringReader StringWriter Writer]))

(defn generate-string
  ^String [value]
  (let [writer (StringWriter.)]
    (with-open [generator (.createGenerator
                          ^JsonFactory (or factory/*json-factory* factory/json-factory)
                          ^Writer writer)]
      (generate/generate generator value factory/default-date-format nil nil))
    (.toString writer)))

(defn parse-string
  ([value] (parse-string value nil))
  ([^String value key-fn]
   (when value
     (with-open [parser (.createParser
                         ^JsonFactory (or factory/*json-factory* factory/json-factory)
                         (StringReader. value))]
       ;; Every caller consumes a complete bounded document. Eager arrays let
       ;; us release the parser even on malformed input or an exception.
       (parse/parse-strict parser key-fn nil nil)))))

(def parse-string-strict parse-string)

(def ^:private parameter-factory
  ;; A PostgreSQL numeric can contain 131072 integer and 16383 fractional digits.
  (factory/make-json-factory {:max-input-number-length 147460 :max-input-name-length 65536}))

(defn parse-parameters-json [value]
  (binding [factory/*json-factory* parameter-factory
            parse/*use-bigdecimals?* true]
    (parse-string value)))
