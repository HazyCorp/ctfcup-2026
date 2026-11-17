(ns portal.files.service
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [portal.config :as config]
            [portal.db :as db]
            [portal.domain :as domain]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (software.amazon.awssdk.services.s3 S3Client S3Configuration)
           (software.amazon.awssdk.services.s3.model PutObjectRequest
                                                     GetObjectRequest
                                                     DeleteObjectRequest
                                                     HeadBucketRequest)
           (software.amazon.awssdk.auth.credentials AwsBasicCredentials StaticCredentialsProvider)
           (software.amazon.awssdk.regions Region)
           (software.amazon.awssdk.http.urlconnection UrlConnectionHttpClient)
           (software.amazon.awssdk.core.sync RequestBody)
           (software.amazon.awssdk.core.checksums RequestChecksumCalculation
                                                  ResponseChecksumValidation)
           (software.amazon.awssdk.core.client.config ClientOverrideConfiguration)
           (java.nio.file Files)
           (java.time Duration)
           (java.net URI URLDecoder URLEncoder)
           (java.io InputStream)
           (java.security MessageDigest SecureRandom)
           (java.util UUID HexFormat)
           (javax.crypto Cipher)
           (javax.crypto.spec SecretKeySpec GCMParameterSpec)))

(def bucket "portal-attachments")

(def max-size 20971520)

(def org-quota (* 25 max-size))
(def max-files-per-org 10000)

(defn client
  [cfg]
  (System/setProperty "aws.requestChecksumCalculation" "WHEN_REQUIRED")
  (System/setProperty "aws.responseChecksumValidation" "WHEN_REQUIRED")
  (-> (S3Client/builder)
      (.endpointOverride (URI/create (:s3-endpoint cfg)))
      (.region (Region/of "garage"))
      (.credentialsProvider (StaticCredentialsProvider/create
                             (AwsBasicCredentials/create
                              (let [k (config/secret (:secrets-dir cfg) "s3-access-key")]
                                (if (= 34 (count k)) (subs k 0 26) k))
                              (config/secret (:secrets-dir cfg) "s3-secret-key"))))
      (.serviceConfiguration (reify
                              java.util.function.Consumer
                                (accept [_ builder]
                                  (.pathStyleAccessEnabled
                                   ^software.amazon.awssdk.services.s3.S3Configuration$Builder
                                   builder
                                   true))))
      (.httpClientBuilder (-> (UrlConnectionHttpClient/builder)
                              (.connectionTimeout (Duration/ofSeconds 5))
                              (.socketTimeout (Duration/ofSeconds 30))))
      (.overrideConfiguration
       (reify
        java.util.function.Consumer
          (accept [_ builder]
            (.apiCallTimeout
             ^software.amazon.awssdk.core.client.config.ClientOverrideConfiguration$Builder builder
             (Duration/ofSeconds 45)))))
      .build))

(defmacro with-client
  "The API owns a shared, thread-safe S3 client. Standalone jobs own theirs."
  [[binding cfg] & body]
  `(if-let [shared# (:s3-client ~cfg)]
     (let [~(with-meta binding {:tag 'software.amazon.awssdk.services.s3.S3Client}) @shared#]
       ~@body)
     (with-open [~(with-meta binding {:tag 'software.amazon.awssdk.services.s3.S3Client}) (client ~cfg)]
       ~@body)))

(defn healthy?
  [cfg]
  (try (with-client [s3 cfg]
         (.headBucket s3
                      (-> (HeadBucketRequest/builder)
                          (.bucket bucket)
                          .build))
         true)
       (catch Exception _ false)))

(defn- attachment-key
  [cfg]
  (let [hex (config/secret (:secrets-dir cfg) "s3-encryption-key")]
    (when-not (and hex (= 64 (count hex)))
      (d/fail! 503 :storage-unavailable "Хранилище файлов недоступно"))
    (SecretKeySpec. (.parseHex (HexFormat/of) hex) "AES")))

(defn- encrypt!
  [^SecretKeySpec key ^bytes plaintext]
  (let [iv (byte-array 12)
        cipher (Cipher/getInstance "AES/GCM/NoPadding")]
    (.nextBytes (SecureRandom.) iv)
    (.init cipher Cipher/ENCRYPT_MODE key (GCMParameterSpec. 128 iv))
    (let [ct (.doFinal cipher plaintext)
          out (byte-array (+ 12 (alength ct)))]
      (System/arraycopy iv 0 out 0 12)
      (System/arraycopy ct 0 out 12 (alength ct))
      out)))

(defn- decrypt!
  [^SecretKeySpec key ^bytes data]
  (let [iv (java.util.Arrays/copyOfRange data 0 12)
        ct (java.util.Arrays/copyOfRange data 12 (alength data))
        cipher (Cipher/getInstance "AES/GCM/NoPadding")]
    (.init cipher Cipher/DECRYPT_MODE key (GCMParameterSpec. 128 iv))
    (.doFinal cipher ct)))

(defn- metadata [row] (dissoc row :object-key :upload-attempt :object-cleaned-at))

(defn- owner!
  [ds member owner-type owner-id write?]
  (let [entity (domain/access-entity! ds member owner-type owner-id)]
    (when write?
      (case owner-type
        "asset" (org/require-role! member #{"engineer"})
        "incident" (org/require-role! member #{"dispatcher" "senior_dispatcher"})
        "workorder" (do (org/require-role! member #{"crew_lead"})
                        (when-not (= (:assignee-id entity) (:user-id member))
                          (d/fail! 403 :forbidden "Отчёт загружает назначенная бригада")))))
    entity))

(defn- query-owner
  [request]
  [(get-in request [:query-params "owner_type"])
   (d/uuid (get-in request [:query-params "owner_id"]))])

(defn- filename!
  [request]
  (let [raw (get-in request [:headers "x-file-name"])
        name (try (URLDecoder/decode (or raw "attachment") "UTF-8")
                  (catch Exception _ (d/fail! 400 :invalid-filename "Некорректное имя файла")))]
    (when-not (and (<= 1 (count name) 200) (not (re-find #"[\x00-\x1f\x7f/\\]" name)))
      (d/fail! 400 :invalid-filename "Некорректное имя файла"))
    name))

(defn- copy-bounded!
  [^InputStream input path]
  (let [digest (MessageDigest/getInstance "SHA-256")
        buffer (byte-array 65536)]
    (with-open [output (io/output-stream (.toFile path))]
      (loop [total 0]
        (let [n (.read input buffer)]
          (if (= -1 n)
            {:size total :sha256 (.formatHex (HexFormat/of) (.digest digest))}
            (do (when (> (+ total n) max-size)
                  (d/fail! 413 :file-too-large "Максимальный размер файла — 20 МиБ"))
                (.update digest buffer 0 n)
                (.write output buffer 0 n)
                (recur (+ total n)))))))))

(defn- delete-object!
  [s3 key]
  (.deleteObject s3
                 (-> (DeleteObjectRequest/builder)
                     (.bucket bucket)
                     (.key key)
                     .build)))

(defn probe!
  [cfg]
  (let [key "__bootstrap/storage-roundtrip"
        payload (.getBytes "portal storage readiness probe" "UTF-8")]
    (with-client [s3 cfg]
      (try (.putObject s3
                       (-> (PutObjectRequest/builder)
                           (.bucket bucket)
                           (.key key)
                           .build)
                       (RequestBody/fromBytes payload))
           (let [result (.asByteArray (.getObjectAsBytes s3
                                                         (-> (GetObjectRequest/builder)
                                                             (.bucket bucket)
                                                             (.key key)
                                                             .build)))]
             (when-not (java.util.Arrays/equals ^bytes payload ^bytes result)
               (throw (ex-info "Storage roundtrip hash mismatch"
                               {:code :storage-integrity-failed})))
             true)
           (finally (delete-object! s3 key))))))

(defn- check-upload-quota!
  [tx organization-id size new-file?]
  (let [{:keys [used total]}
        (db/execute-one! tx
          ["SELECT coalesce(sum(size_bytes) FILTER (WHERE status IN ('pending','ready')),0) AS used,
                   count(*) AS total FROM files WHERE organization_id=?" organization-id])]
    (when (or (> (+ used size) org-quota) (and new-file? (>= total max-files-per-org)))
      (d/fail! 413 :org-quota-exceeded "Превышен лимит хранилища организации."))))

(defn- commit-upload!
  [ds cfg request row attempt ciphertext]
  (db/with-transaction [tx ds]
    ;; The collector takes this same file lock before deleting the object. A writer
    ;; resuming after collection must verify its reservation before touching S3.
    (when-not (db/execute-one! tx
                ["SELECT id FROM files WHERE id=? AND status='pending' AND upload_attempt=? FOR UPDATE"
                 (:id row) attempt])
      (d/fail! 409 :upload-conflict "Резервирование загрузки истекло"))
    (with-client [s3 cfg]
      (.putObject s3
                  (-> (PutObjectRequest/builder)
                      (.bucket bucket)
                      (.key (:object-key row))
                      (.contentType "application/octet-stream")
                      .build)
                  (RequestBody/fromBytes ciphertext)))
    (let [member (d/context! tx request)]
      (owner! tx member (:owner-type row) (:owner-id row) true)
      (let [ready (db/execute-one! tx
                    ["UPDATE files SET status='ready',updated_at=now(),upload_attempt=NULL
                      WHERE id=? RETURNING *" (:id row)])]
        (d/audit-event! tx member (:district-id row) "file" (:id row) "uploaded"
                        {:owner_type (:owner-type row) :owner_id (str (:owner-id row))
                         :size_bytes (:size-bytes row)})
        ready))))

(defn upload!
  [ds cfg request]
  (let [member (d/context! ds request)
        [owner-type owner-id] (query-owner request)
        entity (owner! ds member owner-type owner-id true)
        filename (filename! request)
        content-type (or (:content-type request) "application/octet-stream")
        id (if-let [id (get-in request [:headers "x-upload-id"])]
             (d/uuid id)
             (UUID/randomUUID))
        organization-id (:organization-id member)
        key (str organization-id "/" id)
        attempt (UUID/randomUUID)
        path (Files/createTempFile "portal-upload-"
                                   ".bin"
                                   (make-array java.nio.file.attribute.FileAttribute 0))]
    (try
      (when (> (long (or (:content-length request) 0)) max-size)
        (d/fail! 413 :file-too-large "Максимальный размер файла — 20 МиБ"))
      (let
        [{:keys [size sha256]} (copy-bounded! (:body request) path)
         row
         (db/with-transaction [tx ds]
           ;; Every new reservation for this organization observes the prior committed total.
           (db/execute! tx ["SELECT id FROM organizations WHERE id=? FOR NO KEY UPDATE" organization-id])
           (let [existing (db/execute-one! tx ["SELECT * FROM files WHERE id=? FOR UPDATE" id])]
             (when (and existing
                        (not (and (= organization-id (:organization-id existing))
                                  (= (:user-id member) (:created-by existing))
                                  (= owner-id (:owner-id existing))
                                  (= owner-type (:owner-type existing))
                                  (= sha256 (:sha256 existing))
                                  (= filename (:filename existing)))))
               (d/fail! 409 :upload-conflict "Идентификатор загрузки уже использован"))
             (case (:status existing)
               "ready" existing
               "pending" (d/fail! 409 :upload-pending "Загрузка ещё выполняется")
               (do
                 (check-upload-quota! tx organization-id size (nil? existing))
                 (if existing
                   (db/execute-one! tx ["UPDATE files SET status='pending',updated_at=now(),object_cleaned_at=NULL,upload_attempt=?
                                         WHERE id=? RETURNING *" attempt id])
                   (or (db/execute-one!
                        tx
                        ["INSERT INTO files(id,organization_id,district_id,owner_type,owner_id,filename,
                                            content_type,size_bytes,sha256,status,object_key,created_by,upload_attempt)
                          VALUES (?,?,?,?,?,?,?,?,?,'pending',?,?,?) ON CONFLICT (id) DO NOTHING RETURNING *"
                         id organization-id (:district-id entity) owner-type owner-id filename content-type
                         size sha256 key (:user-id member) attempt])
                       (d/fail! 409 :upload-conflict "Идентификатор загрузки уже использован")))))))]
        (if (= "ready" (:status row))
          {:status 200 :body (metadata row)}
          (try
            (let [ciphertext (encrypt! (attachment-key cfg) (Files/readAllBytes path))
                  ready (commit-upload! ds cfg request row attempt ciphertext)]
              {:status 201 :body (metadata ready)})
            (catch Exception e
              ;; The collector deletes the object under a row lock. A retry can reuse the
              ;; same object key without racing an earlier writer's asynchronous delete.
              (try
                (db/execute! ds ["UPDATE files SET status='failed',updated_at=now(),upload_attempt=NULL
                                  WHERE id=? AND status='pending' AND upload_attempt=?" id attempt])
                (catch Exception _ nil))
              (if (instance? clojure.lang.ExceptionInfo e)
                (throw e)
                (d/fail! 503
                         :storage-unavailable
                         "Не удалось сохранить файл. Повторите загрузку."))))))
      (finally (Files/deleteIfExists path)))))

(defn list!
  [ds request]
  (let [member (d/context! ds request)
        [owner-type owner-id] (query-owner request)]
    (owner! ds member owner-type owner-id false)
    {:status 200
     :body
     {:items
      (mapv
       metadata
       (db/execute!
        ds
        ["SELECT * FROM files WHERE organization_id=? AND owner_type=? AND owner_id=? ORDER BY created_at DESC LIMIT 100"
         (:organization-id member) owner-type owner-id]))}}))

(defn download!
  [ds cfg request]
  (let [member (d/context! ds request)
        row (db/execute-one!
             ds
             ["SELECT * FROM files WHERE id=? AND organization_id=? AND status='ready'"
              (d/uuid (get-in request [:path-params :id])) (:organization-id member)])]
    (when-not row (d/fail! 404 :not-found "Файл не найден"))
    (owner! ds member (:owner-type row) (:owner-id row) false)
    (try (with-client [s3 cfg]
           (let [ciphertext (.asByteArray (.getObjectAsBytes s3
                                                             (-> (GetObjectRequest/builder)
                                                                 (.bucket bucket)
                                                                 (.key (:object-key row))
                                                                 .build)))
                 plaintext (decrypt! (attachment-key cfg) ciphertext)]
             {:status 200
              :headers {"Content-Type" "application/octet-stream"
                        "Content-Length" (str (alength plaintext))
                        "Cache-Control" "private, no-store"
                        "X-Content-SHA256" (:sha256 row)
                        "Content-Disposition"
                        (str "attachment; filename=attachment; filename*=UTF-8''"
                             (str/replace (URLEncoder/encode (:filename row) "UTF-8") "+" "%20"))}
              :body (io/input-stream plaintext)}))
         (catch Exception _ (d/fail! 503 :storage-unavailable "Хранилище файлов недоступно")))))

(defn cleanup!
  [ds cfg]
  (db/with-transaction [tx ds]
    (doseq
      [row
       (db/execute!
        tx
        ["SELECT id,object_key FROM files WHERE object_cleaned_at IS NULL
           AND ((status='failed' AND updated_at<now()-interval '10 minutes')
             OR (status='pending' AND updated_at<now()-interval '1 hour'))
           ORDER BY updated_at LIMIT 100 FOR UPDATE SKIP LOCKED"])]
      (with-client [s3 cfg] (delete-object! s3 (:object-key row)))
      (db/write!
       tx
       ["UPDATE files SET status='failed',updated_at=now(),object_cleaned_at=now(),upload_attempt=NULL WHERE id=? AND status<>'ready'"
        (:id row)]))))

(defn routes
  [ds cfg]
  [["/api/files" {:get #(list! ds %) :post #(upload! ds cfg %)}]
   ["/api/files/:id/content" {:get #(download! ds cfg %)}]])
