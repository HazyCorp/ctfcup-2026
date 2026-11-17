CREATE OR REPLACE FUNCTION list_entities(m jsonb, kind text, query text DEFAULT '') RETURNS jsonb LANGUAGE
    plpgsql AS $$
DECLARE
    rows jsonb;
    tab text=entity_table(kind);

BEGIN
    IF tab IS NULL THEN
        PERFORM fail(400,'invalid_entity');
    END IF;

    IF length(query)>200 THEN
        PERFORM fail(400,'invalid_query');
    END IF;

    EXECUTE
        format('SELECT coalesce(jsonb_agg(row),''[]'') FROM (SELECT to_jsonb(t) AS row FROM %I t WHERE organization_id=$1 AND visible($2,district_id) %s %s ORDER BY created_at DESC,id LIMIT 500) q',tab,
    CASE WHEN kind='asset' THEN 'AND position(lower($3) in lower(designation))>0' ELSE '' END,
    CASE WHEN kind='workorder' AND crew_only(m) THEN 'AND assignee_id=($2->>''user_id'')::uuid' ELSE '' END)
    INTO rows USING (m->>'organization_id')::uuid,m,coalesce(query,'');

    IF kind='workorder' THEN
        SELECT coalesce(jsonb_agg(r||jsonb_build_object('asset_ids',(SELECT coalesce(jsonb_agg(asset_id
            ORDER BY asset_id),'[]') FROM workorder_assets WHERE workorder_id=(r->>'id')::uuid))),'[]') INTO
            rows FROM jsonb_array_elements(rows) r;

    ELSIF kind='shift' AND crew_only(m) THEN
        SELECT coalesce(jsonb_agg(jsonb_set(r,'{snapshot,workorders}',(SELECT coalesce(jsonb_agg(w),'[]') FROM
            jsonb_array_elements(r#>'{snapshot,workorders}') w
        WHERE EXISTS(SELECT 1 FROM workorders WHERE id=(w->>'id')::uuid AND
            assignee_id=(m->>'user_id')::uuid)))),'[]') INTO rows FROM jsonb_array_elements(rows) r;
    END IF;

    RETURN jsonb_build_object('items',rows);
END $$;
