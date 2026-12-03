-- Older events copied the membership request. Emit only recognized, typed grant fields.
CREATE OR REPLACE FUNCTION membership_audit_details(d jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
    SELECT jsonb_strip_nulls(jsonb_build_object(
        'roles',CASE WHEN jsonb_typeof(d->'roles')='array' THEN
            (SELECT coalesce(jsonb_agg(DISTINCT value ORDER BY value),'[]') FROM jsonb_array_elements(d->'roles')
             WHERE value IN ('"org_admin"','"engineer"','"dispatcher"','"senior_dispatcher"','"crew_lead"')) END,
        'district_ids',CASE WHEN jsonb_typeof(d->'district_ids')='array' THEN
            (SELECT coalesce(jsonb_agg(DISTINCT lower(value) ORDER BY lower(value)),'[]')
             FROM jsonb_array_elements_text(d->'district_ids')
             WHERE value ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$') END,
        'enabled',CASE WHEN jsonb_typeof(d->'enabled')='boolean' THEN d->'enabled' END,
        'all_districts',CASE WHEN jsonb_typeof(d->'all_districts')='boolean' THEN d->'all_districts' END))
$$;

CREATE OR REPLACE PROCEDURE gateway_audit(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    oid uuid=(m->>'organization_id')::uuid;
    restricted boolean=crew_only(m);
    size integer=page_size(req->'query',500,500);
    pos record;
    entries refcursor;
BEGIN
    SELECT * INTO pos FROM page_position(req#>>'{query,cursor}');
    OPEN entries FOR
        SELECT to_jsonb(entry) FROM (
            SELECT a.id,a.organization_id,a.district_id,a.actor_id,a.entity_type,a.entity_id,a.action,a.created_at,
                CASE WHEN a.entity_type='membership' THEN membership_audit_details(a.details)
                     WHEN restricted AND a.entity_type='incident' AND w.id IS NULL THEN a.details-'workorder_id'
                     ELSE a.details END AS details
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
                AND (pos.after_time IS NULL OR a.created_at<pos.after_time OR (a.created_at=pos.after_time AND a.id>pos.after_id))
            ORDER BY a.created_at DESC,a.id LIMIT size+1
        ) entry ORDER BY entry.created_at DESC,entry.id;
    result=response(archive_page(entries,size));
END $$;
