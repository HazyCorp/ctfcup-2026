CREATE OR REPLACE PROCEDURE gateway_restoration(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM fail(404,'not_found');
END $$;
