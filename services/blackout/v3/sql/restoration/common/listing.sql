-- All callers page in immutable creation order. Projections are selected from
-- these fixed lists, so long notes and complete templates stay on detail reads.
CREATE OR REPLACE FUNCTION restoration_list(m jsonb, kind text, q jsonb)
RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    table_name text=restoration_table(kind);
    did uuid=nullif(q->>'district_id','')::uuid;
    search text=coalesce(q->>'q','');
    state text=nullif(q->>'status','');
    columns text='r.*';
    search_column text;
    pos record;
    entries refcursor;
    size integer=page_size(q,500,500);
BEGIN
    IF table_name IS NULL THEN PERFORM fail(404,'not_found'); END IF;
    IF did IS NOT NULL THEN PERFORM district(m,did); END IF;
    IF length(search)>200 THEN PERFORM fail(400,'invalid_query'); END IF;
    SELECT * INTO pos FROM page_position(q->>'cursor');
    search_column=CASE kind WHEN 'plans' THEN 'title' ELSE 'name' END;

    IF q->>'view' IN ('list','options') THEN
        columns=CASE kind
            WHEN 'plans' THEN 'id,district_id,created_at,title,status,priority,deadline,coordinator_id'
            WHEN 'templates' THEN 'id,district_id,created_at,name,description,jsonb_array_length(tasks) AS task_count'
            WHEN 'crews' THEN 'id,district_id,created_at,name,leader_id,skills,headcount,status,available_from,available_until'
            WHEN 'vehicles' THEN 'id,district_id,created_at,name,kind,registration,inspection_due,status'
            WHEN 'materials' THEN 'id,district_id,created_at,name,sku,unit,unit_cost,active'
            WHEN 'warehouses' THEN 'id,district_id,created_at,name,address,keeper_id,active'
        END;
        IF q->>'view'='options' THEN
            columns=CASE kind
                WHEN 'crews' THEN 'id,district_id,created_at,name,leader_id'
                WHEN 'vehicles' THEN 'id,district_id,created_at,name'
                WHEN 'materials' THEN 'id,district_id,created_at,name,sku,unit,active'
                WHEN 'warehouses' THEN 'id,district_id,created_at,name,active'
                ELSE columns END;
        END IF;
        search_column=CASE kind
            WHEN 'plans' THEN 'title || '' '' || objective'
            WHEN 'materials' THEN 'name || '' '' || sku'
            WHEN 'vehicles' THEN 'name || '' '' || registration'
            ELSE search_column END;
    END IF;

    IF kind='templates' AND coalesce(q->>'view','') NOT IN ('list','options') THEN
        -- Very large legacy templates have a paged detail view. Keep the
        -- default full representation for single records that fit the wire.
        columns='id,organization_id,district_id,name,description,created_at,author_id,version,'
                ||'CASE WHEN octet_length(tasks::text)>4000000 THEN ''[]''::jsonb ELSE tasks END AS tasks,'
                ||'octet_length(tasks::text)>4000000 AS tasks_truncated,jsonb_array_length(tasks) AS task_count';
    END IF;
    OPEN entries FOR EXECUTE format('
        SELECT to_jsonb(p) FROM (
            SELECT %s FROM %I r
            WHERE organization_id=$1 AND visible($2,district_id)
                AND ($3 IS NULL OR district_id=$3)
                AND ($4='''' OR position(lower($4) IN lower(%s))>0)
                AND %s
                AND ($6 IS NULL OR created_at<$6 OR (created_at=$6 AND id>$7))
            ORDER BY created_at DESC,id LIMIT $8+1
        ) p ORDER BY p.created_at DESC,p.id',
        columns,table_name,search_column,
        CASE WHEN kind IN ('plans','crews','vehicles') THEN '($5 IS NULL OR status=$5)' ELSE '$5 IS NULL' END)
    USING (m->>'organization_id')::uuid,m,did,search,state,pos.after_time,pos.after_id,size;
    RETURN archive_page(entries,size)||jsonb_build_object('limit',size);
END $$;

-- Selector rows use the same member/district visibility as the document lists.
-- They expose only the identifiers and labels needed by a restoration form.
CREATE OR REPLACE FUNCTION restoration_options(m jsonb, kind text, q jsonb)
RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    oid uuid=(m->>'organization_id')::uuid;
    size integer=page_size(q,100,500);
    pos record;
    eid uuid=(q->>'id')::uuid;
    entries refcursor;
BEGIN
    SELECT * INTO pos FROM page_position(q->>'cursor');
    IF kind='members' THEN
        OPEN entries FOR
            SELECT to_jsonb(p) FROM (
                SELECT ms.user_id AS id,u.display_name,ms.enabled,ms.all_districts,ms.roles,ms.created_at,
                    ARRAY(SELECT did FROM unnest(ms.district_ids) did WHERE visible(m,did) ORDER BY did) AS district_ids
                FROM memberships ms JOIN users u ON u.id=ms.user_id
                WHERE ms.organization_id=oid AND member_visible(m,ms.all_districts,ms.district_ids)
                    AND (eid IS NULL OR ms.user_id=eid)
                    AND (pos.after_time IS NULL OR ms.created_at<pos.after_time
                        OR (ms.created_at=pos.after_time AND ms.user_id>pos.after_id))
                ORDER BY ms.created_at DESC,ms.user_id LIMIT size+1
            ) p ORDER BY p.created_at DESC,p.id;
    ELSIF kind IN ('assets','incidents','districts') THEN
        OPEN entries FOR EXECUTE format('
            SELECT to_jsonb(p) FROM (
                SELECT id,created_at,%s FROM %I WHERE organization_id=$1 AND visible($2,%I)
                    AND ($3 IS NULL OR created_at<$3 OR (created_at=$3 AND id>$4))
                    AND ($6 IS NULL OR id=$6) ORDER BY created_at DESC,id LIMIT $5+1
            ) p ORDER BY p.created_at DESC,p.id',
            CASE kind WHEN 'assets' THEN 'district_id,left(designation,120) AS designation'
                      WHEN 'incidents' THEN 'district_id,left(title,200) AS title' ELSE 'name' END,
            kind,CASE kind WHEN 'districts' THEN 'id' ELSE 'district_id' END)
        USING oid,m,pos.after_time,pos.after_id,size,eid;
    ELSE
        PERFORM fail(404,'not_found');
    END IF;
    RETURN archive_page(entries,size);
END $$;

-- Saved templates are immutable. Their original task order is a stable position.
CREATE OR REPLACE FUNCTION restoration_template_page(m jsonb, template_id uuid, q jsonb)
RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    size integer=page_size(q,20,50);
    idx integer;
    tasks_doc jsonb;
    rows jsonb[]='{}';
    item jsonb;
    used integer=0;
BEGIN
    IF q ? 'cursor' AND (q->>'cursor') !~ '^[0-9]{1,6}$' THEN PERFORM fail(400,'invalid_cursor'); END IF;
    idx=coalesce((q->>'cursor')::int,0);
    SELECT t.tasks INTO tasks_doc FROM restoration_templates t
    WHERE t.id=template_id AND t.organization_id=(m->>'organization_id')::uuid AND visible(m,t.district_id);
    IF NOT FOUND THEN PERFORM fail(404,'not_found'); END IF;
    WHILE idx<jsonb_array_length(tasks_doc) AND cardinality(rows)<size LOOP
        item=tasks_doc->idx;
        used=used+octet_length(item::text)+1;
        EXIT WHEN cardinality(rows)>0 AND used>1048576;
        rows=array_append(rows,item);
        idx=idx+1;
    END LOOP;
    RETURN jsonb_build_object('items',rows) || CASE WHEN idx<jsonb_array_length(tasks_doc)
        THEN jsonb_build_object('next_cursor',idx::text) ELSE '{}'::jsonb END;
END $$;
