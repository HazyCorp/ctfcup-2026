(ns portal.http.ingress
  (:require [clojure.string :as str]
            [portal.json :as json])
  (:import [java.nio ByteBuffer]
           [java.util Locale]
           [org.eclipse.jetty.http HttpFields HttpHeader]
           [org.eclipse.jetty.io Content$Source]
           [org.eclipse.jetty.server Handler Handler$Wrapper Request Request$Wrapper Response]
           [org.eclipse.jetty.util Callback]))

(def body-limit 1048576)
(def form-limit 65536)
(def form-fields-limit 1000)

(defn- too-many-fields? [^bytes body]
  (loop [i 0 fields 1]
    (cond (> fields form-fields-limit) true
          (= i (alength body)) false
          :else (recur (inc i) (if (= 38 (aget body i)) (inc fields) fields)))))

(defn- reject! [^Response response ^Callback callback upload?]
  (let [error (if upload?
                {:code "file-too-large" :message "Максимальный размер файла — 20 МиБ"}
                {:code "request_too_large" :message "Запрос слишком большой."})]
    (.setStatus response 413)
    (.put (.getHeaders response) HttpHeader/CONTENT_TYPE "application/json; charset=utf-8")
    (.write response true (ByteBuffer/wrap (.getBytes (json/generate-string {:error error}) "UTF-8")) callback)
    true))

(defn- replay-request [^Request request ^bytes body]
  ;; Jetty and Spring still own form decoding, including duplicate values and encodings.
  (let [source (Content$Source/from (into-array ByteBuffer [(ByteBuffer/wrap body)]))]
    (proxy [Request$Wrapper] [request]
      (read [] (.read source))
      (demand [run] (.demand source run))
      (getLength [] (long (alength body))))))

(defn handler [^Handler downstream]
  (proxy [Handler$Wrapper] [downstream]
    (handle [^Request request ^Response response ^Callback callback]
      (let [content-type (.get (.getHeaders request) HttpHeader/CONTENT_TYPE)
            media-type (some-> content-type (str/split #";" 2) first str/trim
                               (.toLowerCase Locale/ROOT))
            upload? (and (= "POST" (.getMethod request)) (= "/api/files" (.getPath (.getHttpURI request))))
            form? (= "application/x-www-form-urlencoded" media-type)
            limit (cond upload? body-limit form? form-limit :else body-limit)
            length (.getLength request)]
        (cond
          (> length limit) (reject! response callback upload?)
          (or form?
              (and (neg? length)
                   (or (.contains (.getHeaders request) HttpHeader/TRANSFER_ENCODING)
                       (> (.getVersion (.getHttpVersion (.getConnectionMetaData request))) 11))))
          (let [body (.readNBytes (Request/asInputStream request) (int (inc limit)))]
            (if (or (> (alength body) limit) (and form? (too-many-fields? body)))
              (reject! response callback false)
              (.handle downstream (replay-request request body) response callback)))
          :else (.handle downstream request response callback))))))
