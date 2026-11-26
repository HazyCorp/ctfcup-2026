CREATE OR REPLACE PROCEDURE gateway_failed_messages(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM require_role(m,'org_admin');
    result=response(list_entities(m,'failed_message'));
END $$;
