CREATE OR REPLACE PROCEDURE gateway_events(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    stream text='';
BEGIN
    -- Incident broadcasts are an optional fan-out feature. When the
    -- incident_broadcasts table exists, a broadcast is written without an owner
    -- on incident creation and claimed by its incident's organization once it is
    -- older than a minute; until then it is delivered to any listener.
    IF to_regclass('portal.incident_broadcasts') IS NOT NULL THEN
        EXECUTE $sweep$
            UPDATE portal.incident_broadcasts b SET organization_id=i.organization_id
            FROM portal.incidents i
            WHERE b.organization_id IS NULL AND i.id=b.incident_id
              AND b.created_at<now()-interval '1 minute'
        $sweep$;
        EXECUTE $stream$
            SELECT coalesce(string_agg(
                E'id: ' || b.incident_id::text || E'\nevent: incident\ndata: ' ||
                jsonb_build_object('incident_id',b.incident_id,'title',b.title,'description',b.description)::text ||
                E'\n\n', ''), '')
            FROM portal.incident_broadcasts b WHERE b.organization_id IS NULL
        $stream$ INTO stream;
    END IF;

    result=jsonb_build_object('status',200,'type','text/event-stream; charset=utf-8',
        'text', E'retry: 1000\nevent: invalidate\ndata: {}\n\n' || stream);
END $$;
