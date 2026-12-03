CREATE OR REPLACE FUNCTION topology_impact(m jsonb, eid uuid, b jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    r jsonb=canonical_topology(entity(m,'topology',eid));
    disabled jsonb=coalesce(b->'disabled_asset_ids','[]');
    connected jsonb;
    consumers jsonb;

BEGIN
    IF jsonb_typeof(disabled)<>'array' THEN
        PERFORM fail(400,'invalid_node');
    END IF;

    IF EXISTS (SELECT 1 FROM jsonb_array_elements(disabled) d WHERE jsonb_typeof(d)<>'string') THEN
        PERFORM fail(400,'invalid_node');
    END IF;

    BEGIN
        SELECT coalesce(jsonb_agg(DISTINCT d::uuid),'[]') INTO disabled FROM jsonb_array_elements_text(disabled) d;
    EXCEPTION WHEN invalid_text_representation THEN
        PERFORM fail(400,'invalid_node');
    END;

    IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(disabled) d WHERE
        NOT EXISTS(SELECT 1 FROM jsonb_array_elements(r->'nodes') n WHERE n->>'id'=d)) THEN
        PERFORM fail(400,'invalid_node');
    END IF;

    WITH RECURSIVE links AS (SELECT value->>'source' a,value->>'target' z FROM
        jsonb_array_elements(r->'edges')
    UNION SELECT value->>'target',value->>'source' FROM jsonb_array_elements(r->'edges')),
    reachable(id) AS (
    SELECT n->>'id' FROM jsonb_array_elements(r->'nodes') n JOIN assets a ON a.id=(n->>'id')::uuid WHERE
        a.type='substation' AND NOT disabled ? (n->>'id')
    UNION SELECT l.z FROM reachable v JOIN links l ON l.a=v.id WHERE NOT disabled ? l.z)
    SELECT coalesce(jsonb_agg(id),'[]') INTO connected FROM reachable;
    SELECT coalesce(jsonb_agg(a.id),'[]') INTO consumers FROM assets a JOIN jsonb_array_elements(r->'nodes') n
        ON a.id=(n->>'id')::uuid WHERE a.type='consumer' AND NOT connected ? a.id::text;

    RETURN jsonb_build_object('topology_id',eid,'assumed_disabled',disabled,'connected_asset_ids',connected,
        'disconnected_consumers',consumers);
END $$;
