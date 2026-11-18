CREATE OR REPLACE PROCEDURE replace_owner_recovery_code(p_uid uuid, p_password text, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    stored text;
    code text;
BEGIN
    SELECT password_hash INTO stored FROM users WHERE id=p_uid AND enabled AND NOT must_change_password FOR UPDATE;
    IF NOT FOUND OR NOT password_matches(p_password,stored) THEN
        PERFORM fail(403,'invalid_password');
    END IF;
    code := 'owner-' || token();
    INSERT INTO owner_recovery_codes(user_id,code_hash) VALUES(p_uid,hash(code))
        ON CONFLICT(user_id) DO UPDATE SET code_hash=excluded.code_hash;
    result := response(jsonb_build_object('code',code),201);
END $$;

-- Both reset paths and authenticated password changes already hold the user lock.
CREATE OR REPLACE PROCEDURE invalidate_user_credentials(p_uid uuid) LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM owner_recovery_codes WHERE user_id=p_uid;
    UPDATE password_reset_codes SET used_at=now() WHERE user_id=p_uid AND used_at IS NULL;
    DELETE FROM sessions WHERE user_id=p_uid;
    DELETE FROM oauth_tokens WHERE user_id=p_uid;
    DELETE FROM oauth_codes WHERE user_id=p_uid;
END $$;
