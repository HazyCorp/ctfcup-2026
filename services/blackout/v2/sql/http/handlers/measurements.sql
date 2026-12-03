CREATE OR REPLACE PROCEDURE gateway_measurements(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    result=response(measurement_history(m,split_part(req->>'path','/',4)::uuid,coalesce(req->'query','{}')));
END $$;
