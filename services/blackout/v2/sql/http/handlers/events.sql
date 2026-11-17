CREATE OR REPLACE PROCEDURE gateway_events(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    result=jsonb_build_object('status',200,'type','text/event-stream; charset=utf-8','text',E'retry: 1000\nevent: invalidate\ndata: {}\n\n');
END $$;
