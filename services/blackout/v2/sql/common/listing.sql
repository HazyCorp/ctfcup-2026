CREATE OR REPLACE FUNCTION visible_shift(m jsonb, shift_row jsonb) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE
    assigned jsonb;
BEGIN
    IF NOT crew_only(m) THEN
        RETURN shift_row;
    END IF;

    SELECT coalesce(jsonb_agg(item ORDER BY position),'[]') INTO assigned
        FROM jsonb_array_elements(shift_row#>'{snapshot,workorders}') WITH ORDINALITY AS snapshot(item,position)
        JOIN workorders w ON w.id=(item->>'id')::uuid
        WHERE w.organization_id=(m->>'organization_id')::uuid AND w.district_id=(shift_row->>'district_id')::uuid
          AND w.assignee_id=(m->>'user_id')::uuid;
    RETURN jsonb_set(shift_row,'{snapshot,workorders}',assigned);
END $$;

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
        format('SELECT coalesce(jsonb_agg(row),''[]'') FROM (SELECT %s AS row FROM %I t WHERE organization_id=$1 AND visible($2,district_id) %s %s ORDER BY created_at DESC,id LIMIT 500) q',
    CASE WHEN kind='shift' THEN 'visible_shift($2,to_jsonb(t))' ELSE 'to_jsonb(t)' END,tab,
    CASE WHEN kind='asset' THEN 'AND position(lower($3) in lower(designation))>0' ELSE '' END,
    CASE WHEN kind='workorder' AND crew_only(m) THEN 'AND assignee_id=($2->>''user_id'')::uuid' ELSE '' END)
    INTO rows USING (m->>'organization_id')::uuid,m,coalesce(query,'');

    IF kind='workorder' THEN
        SELECT coalesce(jsonb_agg(r||jsonb_build_object('asset_ids',(SELECT coalesce(jsonb_agg(asset_id
            ORDER BY asset_id),'[]') FROM workorder_assets WHERE workorder_id=(r->>'id')::uuid))),'[]') INTO
            rows FROM jsonb_array_elements(rows) r;

    END IF;

    RETURN jsonb_build_object('items',rows);
END $$;
