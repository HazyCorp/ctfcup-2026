CREATE OR REPLACE FUNCTION restoration_list(m jsonb, kind text, q jsonb)
RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    rows jsonb;
    table_name text=restoration_table(kind);
    did uuid=nullif(q->>'district_id','')::uuid;
    search text=coalesce(q->>'q','');
    state text=nullif(q->>'status','');

BEGIN
    IF table_name IS NULL THEN
        PERFORM fail(404,'not_found');
    END IF;

    IF did IS NOT NULL THEN
        PERFORM district(m,did);
    END IF;

    IF length(search)>200 THEN
        PERFORM fail(400,'invalid_query');
    END IF;

    EXECUTE format($query$
        SELECT coalesce(jsonb_agg(doc),'[]') FROM (
            SELECT to_jsonb(r) AS doc FROM %I r
            WHERE organization_id=$1 AND visible($2,district_id)
              AND ($3 IS NULL OR district_id=$3)
              AND position(lower($4) IN lower(%I))>0
              AND ($5 IS NULL OR to_jsonb(r)->>'status'=$5)
            ORDER BY created_at DESC,id LIMIT 500
        ) limited
    $query$,table_name,CASE WHEN kind='plans' THEN 'title' ELSE 'name' END)
    INTO rows USING (m->>'organization_id')::uuid,m,did,search,state;
    RETURN jsonb_build_object('items',rows,'limit',500);
END $$;

