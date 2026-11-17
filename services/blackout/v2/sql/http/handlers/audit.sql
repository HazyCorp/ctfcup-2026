CREATE OR REPLACE PROCEDURE gateway_audit(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    oid uuid=(m->>'organization_id')::uuid;
    restricted boolean=crew_only(m);

BEGIN
    SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(entry ORDER BY created_at DESC,id),'[]')))
    INTO result FROM (
        SELECT a.id,a.created_at,CASE WHEN restricted AND a.entity_type='incident'
                   AND a.details ? 'workorder_id' AND w.id IS NULL
               THEN jsonb_set(to_jsonb(a),'{details}',a.details-'workorder_id') ELSE to_jsonb(a) END AS entry
        FROM audit a
        LEFT JOIN files f ON restricted AND a.entity_type='file' AND f.id=a.entity_id
            AND f.organization_id=a.organization_id AND f.district_id=a.district_id
        LEFT JOIN workorders w ON restricted AND w.organization_id=a.organization_id
            AND w.district_id=a.district_id AND w.assignee_id=(m->>'user_id')::uuid
            AND w.id=CASE WHEN a.entity_type='workorder' THEN a.entity_id
                          WHEN f.owner_type='workorder' THEN f.owner_id
                          WHEN a.entity_type='incident' THEN (a.details->>'workorder_id')::uuid END
        WHERE a.organization_id=oid AND visible(m,a.district_id)
            AND (NOT restricted OR a.entity_type NOT IN ('workorder','file') OR w.id IS NOT NULL
                 OR f.owner_type IN ('asset','incident'))
        ORDER BY a.created_at DESC,a.id LIMIT 500
    ) t;

    RETURN;
END $$;
