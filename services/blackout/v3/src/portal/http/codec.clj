(ns portal.http.codec
  (:require [portal.json :as json]
            [cheshire.factory :as json-factory]
            [cheshire.generate :as json-generate]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [portal.auth :as auth]
            [portal.http.ingress :as ingress]
            [portal.auth.fast-session :as fast-session])
  (:import [java.io InputStream File OutputStream]
           [com.fasterxml.jackson.core JsonFactory JsonGenerator]
           [jakarta.servlet.http HttpServletRequest HttpServletResponse]
           [org.eclipse.jetty.ee10.servlet ServletContextRequest]
           [org.eclipse.jetty.server Request]
           [java.util.function Consumer]
           [java.net URL]
           [java.util UUID]
           [java.time Instant LocalDate OffsetDateTime]))

(defn wire-data
  [value]
  (walk/postwalk (fn [v]
                   (cond (map? v) (into {}
                                        (map (fn [[k x]] [(if (keyword? k)
                                                            (str/replace (name k) "-" "_")
                                                            (str k)) x]))
                                        v)
                         (or (instance? UUID v)
                             (instance? Instant v)
                             (instance? LocalDate v)
                             (instance? OffsetDateTime v))
                         (str v)
                         :else v))
                 value))

(defn error-response
  [status code message]
  {:status status :body {:error {:code (name code) :message message}}})

(defn- write-json-value!
  [^JsonGenerator generator value]
  (cond
    (map? value)
    (do (.writeStartObject generator)
        (doseq [[k v] value]
          (.writeFieldName generator
                          (if (keyword? k) (.replace ^String (name k) \- \_) (str k)))
          (write-json-value! generator v))
        (.writeEndObject generator))
    (or (sequential? value) (set? value))
    (do (.writeStartArray generator)
        (doseq [v value] (write-json-value! generator v))
        (.writeEndArray generator))
    (or (instance? UUID value) (instance? Instant value)
        (instance? LocalDate value) (instance? OffsetDateTime value))
    (.writeString generator (str value))
    :else (json-generate/generate generator value json-factory/default-date-format nil nil)))

(defn write-json!
  "Apply the public key/date representation while writing UTF-8, without copying the tree."
  [^OutputStream stream value]
  (with-open [generator (.createGenerator
                        ^JsonFactory (or json-factory/*json-factory* json-factory/json-factory)
                        stream)]
    (write-json-value! generator value)))

(defn servlet-request
  [^HttpServletRequest request response]
  {:server-port (.getServerPort request)
   :server-name (.getServerName request)
   :remote-addr (.getRemoteAddr request)
   :uri (.getRequestURI request)
   :query-string (.getQueryString request)
   :scheme (keyword (.getScheme request))
   :request-method (keyword (str/lower-case (.getMethod request)))
   :headers (into {}
                  (map (fn [k] [(str/lower-case k) (.getHeader request k)]))
                  (enumeration-seq (.getHeaderNames request)))
   :content-type (.getContentType request)
   :upload-content-type (.getAttribute request ingress/upload-content-type)
   :on-complete (fn [finish]
                  (Request/addCompletionListener
                    (ServletContextRequest/getServletContextRequest request)
                    (reify Consumer (accept [_ _] (finish)))))
   :content-length (.getContentLengthLong request)
   :character-encoding (.getCharacterEncoding request)
   :body (.getInputStream request)
   :servlet-request request
   :servlet-response response
   :identity (.getAttribute request fast-session/identity-attribute)
   :request-membership (.getAttribute request fast-session/membership-attribute)
   :request-datasource (.getAttribute request fast-session/datasource-attribute)})

(defn- parse-request-body [request source]
  (if (or (and (= :post (:request-method request)) (= "/api/assets" (:uri request)))
          (and (= :put (:request-method request)) (str/starts-with? (:uri request) "/api/assets/")))
    (let [body (json/parse-parameters-json source)]
      ;; Only the asset envelope is typed. Nested parameter keys are opaque JSON.
      (if (map? body) (update-keys body keyword) body))
    (json/parse-string source true)))

(defn parse-json
  [request]
  (if (and (not= "/api/files" (:uri request))
           (str/starts-with? (or (:content-type request) "") "application/json"))
    (let [bytes (.readNBytes ^InputStream (:body request) (inc ingress/body-limit))]
      (when (> (alength bytes) ingress/body-limit)
        (auth/failure 413 :request_too_large "Запрос слишком большой."))
      (try (assoc request :body-params (parse-request-body request (String. bytes "UTF-8")))
           (catch Exception _ (auth/failure 400 :invalid_json "Некорректный JSON."))))
    request))

(defn write-response!
  [^HttpServletResponse servlet-response {:keys [status headers body]}]
  (.setStatus servlet-response (or status 200))
  (doseq [[k v] headers] (.setHeader servlet-response k (str v)))
  (.setHeader servlet-response "X-Content-Type-Options" "nosniff")
  (.setHeader servlet-response "Referrer-Policy" (get headers "Referrer-Policy" "same-origin"))
  (.setHeader servlet-response "X-Frame-Options" "SAMEORIGIN")
  (cond (or (map? body) (vector? body))
        (do (.setContentType servlet-response "application/json; charset=utf-8")
            (write-json! (.getOutputStream servlet-response) body))
        (string? body) (.write (.getWriter servlet-response) body)
        (instance? InputStream body) (with-open [in body]
                                       (io/copy in (.getOutputStream servlet-response)))
        (instance? File body) (with-open [in (io/input-stream body)]
                                (io/copy in (.getOutputStream servlet-response)))
        (instance? URL body) (with-open [in (io/input-stream body)]
                               (io/copy in (.getOutputStream servlet-response)))
        (nil? body) nil
        :else (.write (.getWriter servlet-response) (str body))))
