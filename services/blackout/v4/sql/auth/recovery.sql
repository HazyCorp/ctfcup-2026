DROP PROCEDURE IF EXISTS replace_owner_recovery_code(uuid,text,jsonb);

CREATE OR REPLACE PROCEDURE invalidate_user_credentials(p_uid uuid) LANGUAGE plpgsql AS $$
BEGIN
    UPDATE password_reset_codes SET used_at=now() WHERE user_id=p_uid AND used_at IS NULL;
    DELETE FROM sessions WHERE user_id=p_uid;
    DELETE FROM oauth_tokens WHERE user_id=p_uid;
    DELETE FROM oauth_codes WHERE user_id=p_uid;
END $$;
