(ns portal.files.service
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [portal.config :as config]
            [portal.db :as db]
            [portal.domain :as domain]
            [portal.domain-support :as d]
            [portal.organizations.service :as org])
  (:import (software.amazon.awssdk.services.s3 S3Client S3Configuration)
           (software.amazon.awssdk.services.s3.model PutObjectRequest
                                                     GetObjectRequest
                                                     DeleteObjectRequest
                                                     HeadBucketRequest
                                                     S3Exception)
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
           (java.io InputStream ByteArrayInputStream IOException)
           (java.security MessageDigest SecureRandom)
           (java.util UUID HexFormat)
           (java.util.concurrent Semaphore)
           (java.util.concurrent.atomic AtomicInteger)
           (javax.crypto Cipher CipherOutputStream AEADBadTagException)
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
    (when-not hex
      (d/fail! 503 :missing-attachment-key "Отсутствует ключ вложений. Восстановите исходный ключ."))
    (when-not (re-matches #"(?i)[0-9a-f]{64}" hex)
      (d/fail! 503 :invalid-attachment-key "Неверный формат ключа вложений. Восстановите исходный ключ."))
    (SecretKeySpec. (.parseHex (HexFormat/of) hex) "AES")))

(defonce ^:private ^Semaphore transfers (Semaphore. 400))

(defn- with-transfer
  "Hold one of two shared slots through processing and HTTP completion, in either order."
  [request operation]
  (when-not (.tryAcquire transfers)
    (d/fail! 503 :storage-busy "Хранилище занято. Повторите запрос."))
  (let [remaining (AtomicInteger. 2)
        finish #(when (zero? (.decrementAndGet remaining)) (.release transfers))]
    (try
      (try ((:on-complete request) finish)
           (catch Throwable t (finish) (throw t)))
      (operation)
      (finally (finish)))))

(defn- metadata [row] (dissoc row :object-key :upload-attempt :object-cleaned-at :request-id))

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

(defn- encrypt-upload!
  [^SecretKeySpec key ^InputStream input path]
  (let [iv (byte-array 12)
        cipher (Cipher/getInstance "AES/GCM/NoPadding")
        digest (MessageDigest/getInstance "SHA-256")
        buffer (byte-array 65536)]
    (.nextBytes (SecureRandom.) iv)
    (.init cipher Cipher/ENCRYPT_MODE key (GCMParameterSpec. 128 iv))
    (with-open [output (io/output-stream (.toFile path))]
      (.write output iv)
      (with-open [encrypted (CipherOutputStream. output cipher)]
        (loop [total 0]
          (let [n (.read input buffer)]
            (if (= -1 n)
              {:size total :sha256 (.formatHex (HexFormat/of) (.digest digest))}
              (do (when (> (+ total n) max-size)
                    (d/fail! 413 :file-too-large "Максимальный размер файла — 20 МиБ"))
                  (.update digest buffer 0 n)
                  (.write encrypted buffer 0 n)
                  (recur (+ total n))))))))))

(defn- verified-content
  [^SecretKeySpec key row ^InputStream input]
  ;; Bound the allocation by the authorized database row, even if S3 metadata is wrong.
  (let [size (:size-bytes row)]
    (when-not (and (integer? size) (<= 0 size max-size)
                   (string? (:sha256 row)) (re-matches #"[0-9a-f]{64}" (:sha256 row)))
      (throw (IOException. "Invalid attachment metadata")))
    (let [wire (byte-array (+ size 28))
          cipher (Cipher/getInstance "AES/GCM/NoPadding")]
      (when-not (and (= (alength wire) (.readNBytes input wire 0 (alength wire)))
                     (= -1 (.read input)))
        (throw (IOException. "Attachment length mismatch")))
      (.init cipher Cipher/DECRYPT_MODE key (GCMParameterSpec. 128 wire 0 12))
      (let [plaintext (.doFinal cipher wire 12 (- (alength wire) 12))]
        (when-not (= size (alength plaintext))
          (throw (IOException. "Attachment length mismatch")))
        (ByteArrayInputStream. plaintext)))))

(defn- key-fingerprint [^SecretKeySpec key]
  (.formatHex (HexFormat/of) (.digest (MessageDigest/getInstance "SHA-256") (.getEncoded key))))

(defn- stored-fingerprint [ds]
  (:fingerprint (db/execute-one! ds ["SELECT fingerprint FROM attachment_key_identity WHERE singleton"])))

(defn- match-fingerprint! [known fingerprint]
  (when-not (= known fingerprint)
    (d/fail! 503 :attachment-key-mismatch "Ключ вложений не совпадает с ключом базы. Восстановите исходный ключ.")))

(defn- checked-key [ds cfg]
  (let [key (attachment-key cfg)]
    (match-fingerprint! (stored-fingerprint ds) (key-fingerprint key))
    key))

(defn- authentic-object? [^S3Client s3 key row]
  (try
    (with-open [input (.getObject s3 (-> (GetObjectRequest/builder) (.bucket bucket)
                                         (.key (:object-key row)) .build))]
      (try (with-open [_ (verified-content key row input)] true)
           (catch IOException _ (.abort input) false)
           (catch AEADBadTagException _ (.abort input) false)))
    (catch S3Exception e
      (if (= 404 (.statusCode e)) false (throw e)))))

(defn- verify-historical-key! [tx cfg key]
  ;; Old releases stored no key ID. Try later rows if one object's backup is
  ;; missing or corrupt. Never return its plaintext or log its metadata.
  (with-client [s3 cfg]
    (loop [cursor nil seen? false]
      (let [rows (db/execute! tx
                   (cond-> [(str "SELECT id,object_key,size_bytes,sha256 FROM files
                                  WHERE status IN ('ready','pending')"
                                 (when cursor " AND id>?") " ORDER BY id LIMIT 32")]
                     cursor (conj cursor)))]
        (cond
          (some #(authentic-object? s3 key %) rows) true
          (seq rows) (recur (:id (peek rows)) true)
          seen? (throw (ex-info "Unable to verify the historical attachment key against a stored file"
                                {:code :unverified-attachment-key}))
          :else true)))))

(defn ensure-key! [ds cfg]
  (let [key (attachment-key cfg)
        fingerprint (key-fingerprint key)]
    (if-let [known (stored-fingerprint ds)]
      (match-fingerprint! known fingerprint)
      (db/with-transaction [tx ds]
        (db/execute-one! tx ["SELECT pg_advisory_xact_lock(27102703)"])
        (if-let [known (stored-fingerprint tx)]
          (match-fingerprint! known fingerprint)
          (do
            (db/execute! tx ["LOCK TABLE files IN SHARE MODE"])
            (verify-historical-key! tx cfg key)
            (db/execute! tx ["INSERT INTO attachment_key_identity(fingerprint) VALUES (?)" fingerprint])))))
    true))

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
  [ds cfg request row attempt path]
  ;; Verify the reservation under a short transaction, then release the connection
  ;; before the S3 roundtrip so the upload never holds a pool slot.
  (db/with-transaction [tx ds]
    (when-not (db/execute-one! tx
                ["SELECT id FROM files WHERE id=? AND status='pending' AND upload_attempt=? FOR UPDATE"
                 (:id row) attempt])
      (d/fail! 409 :upload-conflict "Резервирование загрузки истекло")))
  (with-client [s3 cfg]
    (.putObject s3
                (-> (PutObjectRequest/builder)
                    (.bucket bucket)
                    (.key (:object-key row))
                    (.contentType "application/octet-stream")
                    .build)
                (RequestBody/fromFile ^java.nio.file.Path path)))
  (db/with-transaction [tx ds]
    (let [member (d/context! tx request)]
      (owner! tx member (:owner-type row) (:owner-id row) true)
      (let [ready (db/execute-one! tx
                    ["UPDATE files SET status='ready',updated_at=now(),upload_attempt=NULL
                      WHERE id=? RETURNING *" (:id row)])]
        (d/audit-event! tx member (:district-id row) "file" (:id row) "uploaded"
                        {:owner_type (:owner-type row) :owner_id (str (:owner-id row))
                         :size_bytes (:size-bytes row)})
        ready))))

(defn- store-upload!
  [ds cfg request member owner-type owner-id entity]
  (let [filename (filename! request)
        content-type (or (:upload-content-type request) (:content-type request) "application/octet-stream")
        request-id (some-> (get-in request [:headers "x-upload-id"]) d/uuid)
        organization-id (:organization-id member)
        attempt (UUID/randomUUID)
        path (Files/createTempFile "portal-upload-"
                                   ".bin"
                                   (make-array java.nio.file.attribute.FileAttribute 0))]
    (try
      (when (> (long (or (:content-length request) 0)) max-size)
        (d/fail! 413 :file-too-large "Максимальный размер файла — 20 МиБ"))
      (let
        [{:keys [size sha256]} (encrypt-upload! (checked-key ds cfg) (:body request) path)
         row
         (db/with-transaction [tx ds]
           ;; Every new reservation for this organization observes the prior committed total.
           (db/execute! tx ["SELECT id FROM organizations WHERE id=? FOR NO KEY UPDATE" organization-id])
           (let [existing (db/execute-one! tx
                            ["SELECT * FROM files WHERE organization_id=? AND created_by=?
                                AND coalesce(request_id,id)=? FOR UPDATE"
                             organization-id (:user-id member) request-id])]
             (when (and existing
                        (not (and (= owner-id (:owner-id existing))
                                  (= owner-type (:owner-type existing))
                                  (= size (:size-bytes existing))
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
                                         WHERE id=? RETURNING *" attempt (:id existing)])
                   (let [id (UUID/randomUUID)]
                     (db/execute-one!
                      tx
                      ["INSERT INTO files(id,request_id,organization_id,district_id,owner_type,owner_id,filename,
                                          content_type,size_bytes,sha256,status,object_key,created_by,upload_attempt)
                        VALUES (?,?,?,?,?,?,?,?,?,?,'pending',?,?,?) RETURNING *"
                       id request-id organization-id (:district-id entity) owner-type owner-id filename content-type
                       size sha256 (str id) (:user-id member) attempt])))))))]
        (if (= "ready" (:status row))
          {:status 200 :body (metadata row)}
          (try
            (let [ready (commit-upload! ds cfg request row attempt path)]
              {:status 201 :body (metadata ready)})
            (catch Exception e
              ;; The collector deletes the object under a row lock. A retry can reuse the
              ;; same object key without racing an earlier writer's asynchronous delete.
              (try
                (db/execute! ds ["UPDATE files SET status='failed',updated_at=now(),upload_attempt=NULL
                                  WHERE id=? AND status='pending' AND upload_attempt=?" (:id row) attempt])
                (catch Exception _ nil))
              (if (instance? clojure.lang.ExceptionInfo e)
                (throw e)
                (d/fail! 503
                         :storage-unavailable
                         "Не удалось сохранить файл. Повторите загрузку."))))))
      (finally (Files/deleteIfExists path)))))

(defn upload!
  [ds cfg request]
  (let [member (d/context! ds request)
        [owner-type owner-id] (query-owner request)
        entity (owner! ds member owner-type owner-id true)]
    (with-transfer request #(store-upload! ds cfg request member owner-type owner-id entity))))

(defn list!
  [ds request]
  (let [member (d/context! ds request)
        [owner-type owner-id] (query-owner request)
        status (get-in request [:query-params "status"])]
    (owner! ds member owner-type owner-id false)
    (when (and status (not (#{"pending" "ready" "failed"} status)))
      (d/fail! 400 :invalid-status "Некорректное состояние вложения"))
    {:status 200
     :body (d/archive-page ds (:query-params request) 100
             (str "SELECT id,organization_id,district_id,owner_type,owner_id,filename,content_type,
                          size_bytes,sha256,status,created_by,created_at,updated_at
                     FROM files WHERE organization_id=? AND owner_type=? AND owner_id=?"
                  (when status " AND status=?"))
             (cond-> [(:organization-id member) owner-type owner-id] status (conj status)))}))

(defn download!
  [ds cfg request]
  (let [member (d/context! ds request)
        row (db/execute-one!
             ds
             ["SELECT * FROM files WHERE id=? AND organization_id=? AND status='ready'"
              (d/uuid (get-in request [:path-params :id])) (:organization-id member)])]
    (when-not row (d/fail! 404 :not-found "Файл не найден"))
    (owner! ds member (:owner-type row) (:owner-id row) false)
    (with-transfer
      request
      (fn []
        (try
          (with-client [s3 cfg]
            (with-open [input (.getObject s3 (-> (GetObjectRequest/builder)
                                                 (.bucket bucket)
                                                 (.key (or (try (str (UUID/fromString (:filename row)))
                                                                (catch IllegalArgumentException _ nil))
                                                           (:object-key row)))
                                                 .build))]
              (let [body (try (verified-content (attachment-key cfg) row input)
                              (catch Exception e
                                (.abort input)
                                (throw e)))]
                {:status 200
                 :headers {"Content-Type" "application/octet-stream"
                           "Content-Length" (str (:size-bytes row))
                           "Cache-Control" "private, no-store"
                           "X-Content-SHA256" (:sha256 row)
                           "Content-Disposition"
                           (str "attachment; filename=attachment; filename*=UTF-8''"
                                (str/replace (URLEncoder/encode (:filename row) "UTF-8") "+" "%20"))}
                 :body body})))
          (catch Exception _ (d/fail! 503 :storage-unavailable "Хранилище файлов недоступно")))))))

(defn cleanup!
  [ds cfg]
  ;; One S3 client for the whole sweep: tombstones arrive faster than uploads
  ;; fail, so the sweep can be large and must not pay a client per object.
  (with-client [s3 cfg]
    (db/with-transaction [tx ds]
      ;; Tombstones written by the org-scoped prune after it deletes files rows:
      ;; the row is gone, so this is the only remaining reference to the object.
      (doseq [row
              (db/execute!
               tx
               ["SELECT object_key FROM file_object_tombstones
                   ORDER BY created_at LIMIT 1000 FOR UPDATE SKIP LOCKED"])]
        (delete-object! s3 (:object-key row))
        (db/write! tx ["DELETE FROM file_object_tombstones WHERE object_key=?" (:object-key row)]))
      (doseq
        [row
         (db/execute!
          tx
          ["SELECT id,object_key FROM files WHERE object_cleaned_at IS NULL
             AND ((status='failed' AND updated_at<now()-interval '10 minutes')
               OR (status='pending' AND updated_at<now()-interval '1 hour'))
             ORDER BY updated_at LIMIT 100 FOR UPDATE SKIP LOCKED"])]
        (delete-object! s3 (:object-key row))
        (db/write!
         tx
         ["UPDATE files SET status='failed',updated_at=now(),object_cleaned_at=now(),upload_attempt=NULL WHERE id=? AND status<>'ready'"
          (:id row)])))))

(defn routes
  [ds cfg]
  [["/api/files" {:get #(list! ds %) :post #(upload! ds cfg %)}]
   ["/api/files/:id/content" {:get #(download! ds cfg %)}]])
