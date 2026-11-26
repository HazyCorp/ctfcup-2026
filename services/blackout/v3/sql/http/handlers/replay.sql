CREATE OR REPLACE PROCEDURE gateway_replay(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    CALL replay_message(m,split_part(req->>'path','/',4)::uuid,coalesce(req->'body','{}'),result);
END $$;
