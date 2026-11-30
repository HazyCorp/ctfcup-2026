(ns portal.auth.management
  (:require [next.jdbc :as jdbc]
            [portal.auth :as auth]
            [portal.auth.recovery :as recovery]
            [portal.db :as db]
            [portal.organizations.service :as organizations])
  (:import [java.util UUID]))

(defn admin!
  [ds request]
  (let [user (auth/require-user! request)
        member (organizations/require-membership! ds
                                                  (:id user)
                                                  (get-in request [:headers "x-organization-id"]))]
    (organizations/require-role! member #{"org_admin"})
    (when-not (:all-districts member)
      (auth/failure
       403
       :forbidden
       "Для управления общими учётными данными требуется доступ ко всем районам организации."))
    member))

(defn- lock-admin! [tx member request]
  (db/execute-one! tx ["SELECT id FROM organizations WHERE id=? FOR NO KEY UPDATE"
                       (:organization-id member)])
  (admin! tx request))

(defn create-reset!
  [ds request]
  (let [member (admin! ds request)
        target (organizations/uuid (get-in request [:path-params :id]))
        code (recovery/random-code)]
    (jdbc/with-transaction [tx ds]
      (db/execute-one! tx ["SELECT id FROM users WHERE id=? FOR UPDATE" target])
      (let [member (lock-admin! tx member request)
            memberships (db/execute!
                         tx
                         ["SELECT organization_id AS id FROM memberships WHERE user_id=?" target])]
        (when-not (some #(= (:id %) (:organization-id member)) memberships)
          (auth/failure 404 :not_found "Сотрудник не найден."))
        (when-not (= 1 (count memberships))
          (auth/failure 409
                        :shared_account
                        "Для общей учётной записи требуется самостоятельная смена пароля."))
        (db/execute!
         tx
         ["UPDATE password_reset_codes SET used_at=now() WHERE user_id=? AND used_at IS NULL"
          target])
        (db/execute!
         tx
         ["INSERT INTO password_reset_codes(id,organization_id,user_id,code_hash,expires_at,issued_by) VALUES (?,?,?,?,clock_timestamp()+interval '15 minutes',?)"
          (UUID/randomUUID) (:organization-id member) target (recovery/digest code) (:user-id member)])
        (auth/audit-user! tx (:user-id member) target "reset_requested"
                          {:method "admin_recovery_code" :actor_kind "authenticated_user" :issuer_role "org_admin"}
                          [(:organization-id member)])))
    {:code code :expires-in 900}))

(defn- admin-reset! [tx user-id code-hash organization-id]
  ;; Grant changes take the target user lock first, then the organization lock.
  ;; Evaluate expiration against wall-clock time after those locks are acquired.
  (db/execute-one! tx ["SELECT id FROM organizations WHERE id=? FOR NO KEY UPDATE" organization-id])
  (let [reset (db/execute-one! tx
                ["SELECT issued_by FROM password_reset_codes
                  WHERE user_id=? AND organization_id=? AND code_hash=? AND used_at IS NULL
                    AND expires_at>clock_timestamp() AND issued_by IS NOT NULL FOR UPDATE"
                 user-id organization-id code-hash])]
    (when-not reset (auth/failure 400 :invalid_code "Код недействителен или истёк."))
    (let [memberships (db/execute! tx ["SELECT organization_id FROM memberships WHERE user_id=?" user-id])]
      (when-not (and (= 1 (count memberships))
                     (= organization-id (:organization-id (first memberships))))
        (auth/failure 409 :shared_account "Членства изменились; код восстановления недействителен.")))
    (let [issuer (organizations/require-role!
                   (organizations/require-membership! tx (:issued-by reset) organization-id)
                   #{"org_admin"})]
      (when-not (:all-districts issuer)
        (auth/failure 403 :forbidden "Права выдавшего код администратора изменились.")))
    (:issued-by reset)))

(defn reset-password!
  [ds request]
  (let [{:keys [code new_password]} (:body-params request)]
    (auth/valid-password! new_password)
    (when-not (and (string? code) (<= 32 (count code) 100))
      (auth/failure 400 :invalid_code "Код недействителен или истёк."))
    (let [code-hash (recovery/digest code)
          {:keys [user-id organization-id]} (db/execute-one! ds
               ["SELECT user_id,organization_id FROM password_reset_codes
                 WHERE code_hash=? AND used_at IS NULL AND expires_at>clock_timestamp()" code-hash])]
      (when-not user-id (auth/failure 400 :invalid_code "Код недействителен или истёк."))
      (let [password-hash (auth/hash-password new_password)]
        (jdbc/with-transaction [tx ds]
          (when-not (db/execute-one! tx ["SELECT id FROM users WHERE id=? AND enabled FOR UPDATE" user-id])
            (auth/failure 400 :invalid_code "Код недействителен или истёк."))
          (let [issuer (admin-reset! tx user-id code-hash organization-id)]
            (db/execute! tx ["UPDATE users SET password_hash=?,must_change_password=false,updated_at=now(),
                              credential_version=credential_version+1 WHERE id=?" password-hash user-id])
            (recovery/invalidate-credentials! tx user-id)
            (auth/audit-user! tx nil user-id "password_reset"
                              {:method "admin_recovery_code" :actor_kind "code_holder"
                               :issued_by (str issuer) :issuer_role "org_admin"}
                              [organization-id])))))
    {:ok true}))

(defn routes
  [ds config]
  [["/api/members/:id/reset" {:post #(hash-map :status 201 :body (create-reset! ds %))}]
   ["/api/auth/reset" {:post #(hash-map :status 200 :body (reset-password! ds %))}]])
