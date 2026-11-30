CREATE TABLE portal_http_sessions (
    primary_id char(36) PRIMARY KEY REFERENCES spring_session(primary_id) ON DELETE CASCADE,
    user_id uuid REFERENCES users(id) ON DELETE CASCADE,
    csrf_token text
);
CREATE INDEX portal_http_sessions_user_idx ON portal_http_sessions(user_id);

-- Direct SQL changes and other Spring processes must never leave stale
-- authentication attributes in the projection. A normal save rebuilds it in
-- the same transaction; legacy sessions use the standard repository once.
CREATE FUNCTION invalidate_http_session_projection() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog,public,pg_temp AS $$
BEGIN
    IF TG_OP<>'INSERT' THEN
        DELETE FROM public.portal_http_sessions WHERE primary_id=OLD.session_primary_id;
    END IF;
    IF TG_OP<>'DELETE' THEN
        DELETE FROM public.portal_http_sessions WHERE primary_id=NEW.session_primary_id;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER spring_session_projection_invalidated
AFTER INSERT OR UPDATE OR DELETE ON spring_session_attributes
FOR EACH ROW EXECUTE FUNCTION invalidate_http_session_projection();
