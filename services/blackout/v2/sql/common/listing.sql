CREATE OR REPLACE FUNCTION page_size(q jsonb, default_size integer, max_size integer)
RETURNS integer LANGUAGE plpgsql AS $$
DECLARE
    value text=q->>'limit';
BEGIN
    IF value IS NULL THEN RETURN default_size; END IF;
    IF value !~ '^[0-9]{1,4}$' OR value::integer NOT BETWEEN 1 AND max_size THEN
        PERFORM fail(400,'invalid_limit');
    END IF;
    RETURN value::integer;
END $$;

-- Keep cursor validation and tie ordering identical across all archive readers.
CREATE OR REPLACE FUNCTION page_position(cursor_text text, OUT after_time timestamptz, OUT after_id uuid)
LANGUAGE plpgsql AS $$
BEGIN
    IF cursor_text IS NOT NULL THEN
        IF cursor_text !~ '^[0-9T:.+Z-]{10,40}[|][0-9a-fA-F-]{36}$' THEN
            PERFORM fail(400,'invalid_cursor');
        END IF;
        after_time=split_part(cursor_text,'|',1)::timestamptz;
        after_id=split_part(cursor_text,'|',2)::uuid;
    END IF;
EXCEPTION WHEN invalid_datetime_format OR datetime_field_overflow OR invalid_text_representation THEN
    PERFORM fail(400,'invalid_cursor');
END $$;

-- The caller's cursor already enforces visibility and orders by created_at DESC,id ASC.
-- Stop reading at the byte budget, and allow an unusually large first record on its own.
CREATE OR REPLACE FUNCTION archive_page(entries refcursor, page_limit integer) RETURNS jsonb
LANGUAGE plpgsql AS $$
DECLARE
    rows jsonb[]='{}';
    entry jsonb;
    total integer=0;
    last_cursor text;
    more boolean=false;
BEGIN
    LOOP
        FETCH entries INTO entry;
        EXIT WHEN NOT FOUND;
        total=total+octet_length(entry::text)+1;
        IF cardinality(rows)>0 AND (cardinality(rows)>=page_limit OR total>1048576) THEN
            more=true;
            EXIT;
        END IF;
        rows=array_append(rows,entry);
        last_cursor=(entry->>'created_at')||'|'||(entry->>'id');
    END LOOP;
    CLOSE entries;
    RETURN jsonb_build_object('items',rows) ||
        CASE WHEN more THEN jsonb_build_object('next_cursor',last_cursor) ELSE '{}'::jsonb END;
END $$;

CREATE OR REPLACE FUNCTION document_page(m jsonb, kind text, q jsonb, exporting boolean DEFAULT false)
RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    size integer=page_size(q,CASE WHEN exporting THEN 64 ELSE 500 END,CASE WHEN exporting THEN 64 ELSE 500 END);
    cursor_text text=q->>'cursor';
    after_time timestamptz;
    after_id uuid;
    term text=coalesce(q->>'q','');
    cols text;
    entries refcursor;
    projection text;
    scope_filter text;
    r jsonb;
BEGIN
    IF length(term)>200 THEN PERFORM fail(400,'invalid_query'); END IF;
    SELECT p.after_time,p.after_id INTO after_time,after_id FROM page_position(cursor_text) p;
    IF kind='asset' THEN
        cols=CASE WHEN exporting THEN 'designation,restrictions,'
                  ELSE 'left(designation,120) AS designation,length(designation)>120 AS designation_truncated,' END
             ||'type,updated_at';
    ELSIF kind='shift' THEN
        cols='left(summary,240) AS summary,length(summary)>240 AS summary_truncated,outgoing_user_id,incoming_user_id,status,accepted_at';
    ELSIF kind IN ('incident','switching','workorder','planned_outage','topology') AND NOT exporting THEN
        -- Keep ordinary list rows compatible with detail-aware clients. Only
        -- materialize full documents as the cursor advances to the byte budget.
        projection=CASE kind
            WHEN 'topology' THEN 'canonical_topology(to_jsonb(t),true)'
            WHEN 'workorder' THEN 'to_jsonb(t)||jsonb_build_object(''asset_ids'',coalesce((
                SELECT jsonb_agg(a.asset_id ORDER BY a.asset_id) FROM workorder_assets a
                WHERE a.workorder_id=t.id),''[]''::jsonb))'
            ELSE 'to_jsonb(t)' END;
        scope_filter=CASE
            WHEN kind='workorder' AND (crew_only(m) OR q->>'assignee'='me')
                THEN 'AND t.assignee_id=($2->>''user_id'')::uuid'
            WHEN kind='topology' AND q->>'status'='published' THEN 'AND t.status=''published'''
            ELSE '' END;
        OPEN entries FOR EXECUTE format('
            SELECT %s FROM %I t
            WHERE t.organization_id=$1 AND visible($2,t.district_id) %s
              AND ($3 IS NULL OR t.created_at<$3 OR (t.created_at=$3 AND t.id>$4))
            ORDER BY t.created_at DESC,t.id LIMIT $5+1',projection,entity_table(kind),scope_filter)
            USING (m->>'organization_id')::uuid,m,after_time,after_id,size;
        RETURN archive_page(entries,size);
    ELSE
        PERFORM fail(400,'invalid_entity');
    END IF;

    -- Historical CSV designations can include padding. Budget their actual bytes
    -- before fetching them, and deliver an oversized single record on its own.
    EXECUTE format('
        WITH candidates AS MATERIALIZED (
            SELECT id,created_at,%s AS bytes FROM %I
            WHERE organization_id=$1 AND visible($2,district_id)
              AND ($3 IS NULL OR created_at<$3 OR (created_at=$3 AND id>$4)) %s
            ORDER BY created_at DESC,id LIMIT $5+1
        ), ranked AS (
            SELECT *,row_number() OVER w AS n,sum(bytes) OVER w AS total
            FROM candidates WINDOW w AS (ORDER BY created_at DESC,id)
        ), page AS MATERIALIZED (
            SELECT id,created_at FROM ranked WHERE n<=$5 AND (n=1 OR total<=524288)
        ), items AS (
            SELECT t.id,t.organization_id,t.district_id,t.version,t.created_at,%s
            FROM page JOIN %I t USING(id)
        )
        SELECT jsonb_build_object(''items'',coalesce((SELECT jsonb_agg(to_jsonb(i) ORDER BY created_at DESC,id)
                                                     FROM items i),''[]'')) ||
               CASE WHEN (SELECT count(*) FROM candidates)>(SELECT count(*) FROM page)
                    THEN jsonb_build_object(''next_cursor'',(SELECT (to_jsonb(created_at)#>>''{}'') || ''|'' || id::text
                                                             FROM page ORDER BY created_at,id DESC LIMIT 1))
                    ELSE ''{}''::jsonb END',
        CASE WHEN exporting THEN 'octet_length(designation)+octet_length(restrictions)' ELSE '0' END,
        entity_table(kind),
        CASE WHEN kind='asset' THEN 'AND ($6='''' OR position(lower($6) in lower(designation))>0)' WHEN kind='shift' THEN CASE WHEN term='' THEN '' ELSE 'OR position(''' || term || ''' in lower(summary))>0' END ELSE '' END,
        cols,entity_table(kind))
    INTO r USING (m->>'organization_id')::uuid,m,after_time,after_id,size,term;
    RETURN r;
END $$;

CREATE OR REPLACE FUNCTION shift_detail(m jsonb, shift_row jsonb, q jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    cursor_text text=q->>'cursor';
    size integer=page_size(q,50,100);
BEGIN
    IF cursor_text IS NOT NULL AND cursor_text !~ '^(incidents|switching|workorders)[|][0-9]{1,10}$' THEN
        PERFORM fail(400,'invalid_cursor');
    END IF;
    RETURN shift_row || shift_snapshot_page((shift_row->>'id')::uuid,(m->>'organization_id')::uuid,
                       (shift_row->>'district_id')::uuid,CASE WHEN crew_only(m) THEN (m->>'user_id')::uuid END,
                       coalesce(split_part(cursor_text,'|',1),''),coalesce(split_part(cursor_text,'|',2)::bigint,0),size);
END $$;

-- Preserve the existing SQL entry points as well as the HTTP list shape.
CREATE OR REPLACE FUNCTION list_topology(m jsonb, published_only boolean) RETURNS jsonb
    LANGUAGE sql AS $$
    SELECT document_page(m,'topology',CASE WHEN published_only THEN '{"status":"published"}'::jsonb
                                           ELSE '{}'::jsonb END)
$$;

CREATE OR REPLACE FUNCTION list_entities(m jsonb, kind text, query text DEFAULT '') RETURNS jsonb
LANGUAGE plpgsql AS $$
BEGIN
    IF kind='failed_message' THEN
        IF length(query)>200 THEN PERFORM fail(400,'invalid_query'); END IF;
        RETURN (SELECT jsonb_build_object('items',coalesce(jsonb_agg(to_jsonb(t) ORDER BY t.created_at DESC,t.id),'[]'))
                FROM (SELECT * FROM failed_messages WHERE organization_id=(m->>'organization_id')::uuid
                      AND visible(m,district_id) ORDER BY created_at DESC,id LIMIT 500) t);
    END IF;
    RETURN document_page(m,kind,jsonb_build_object('q',query));
END $$;
