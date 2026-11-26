CREATE OR REPLACE PROCEDURE gateway_events(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    stream text;
BEGIN
    SELECT coalesce(string_agg(
        E'id: ' || b.incident_id::text || E'\nevent: incident\ndata: ' ||
        jsonb_build_object('incident_id',b.incident_id,'title',b.title,'description',b.description)::text ||
        E'\n\n', ''), '')
    INTO stream
    FROM incident_broadcasts b
    WHERE b.organization_id IS NULL;

    result=jsonb_build_object('status',200,'type','text/event-stream; charset=utf-8',
        'text', E'retry: 1000\nevent: invalidate\ndata: {}\n\n' || stream);
END $$;
