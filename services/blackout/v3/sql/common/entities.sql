CREATE OR REPLACE FUNCTION entity_table(kind text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
    RETURN CASE kind WHEN 'asset' THEN 'assets' WHEN 'incident' THEN 'incidents' WHEN 'workorder' THEN
        'workorders'
    WHEN 'switching' THEN 'switching_programs' WHEN 'topology' THEN 'topology_versions' WHEN 'planned_outage'
        THEN 'planned_outages'
    WHEN 'shift' THEN 'shifts' WHEN 'failed_message' THEN 'failed_messages' END;
END $$;

CREATE OR REPLACE FUNCTION entity(m jsonb, kind text, id uuid, locked boolean DEFAULT false) RETURNS jsonb
    AS '$libdir/blackout_crypto', 'blackout_entity' LANGUAGE C PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION version(doc jsonb, b jsonb) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF jsonb_typeof(b->'version') IS DISTINCT FROM 'number' OR doc->'version' IS DISTINCT FROM b->'version'
        THEN
        PERFORM fail(409,'version_conflict');
    END IF;
END $$;
