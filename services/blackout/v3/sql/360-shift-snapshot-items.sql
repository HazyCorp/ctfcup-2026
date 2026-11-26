SET search_path = portal, public;

SELECT NOT EXISTS (SELECT FROM schema_migrations WHERE name='360-shift-snapshot-items.sql') AS install_shift_items \gset
\if :install_shift_items
-- Historical arrays are immutable. Keep each original item and its order,
-- including documents that have since been changed or closed.
CREATE TABLE shift_snapshot_items (
    shift_id uuid NOT NULL REFERENCES shifts(id) ON DELETE CASCADE,
    kind text NOT NULL,
    position bigint NOT NULL,
    document_id uuid NOT NULL,
    item jsonb NOT NULL,
    item_bytes integer GENERATED ALWAYS AS (octet_length(item::text)) STORED,
    PRIMARY KEY (shift_id,kind,position)
);
ALTER TABLE shift_snapshot_items ALTER COLUMN item SET STATISTICS 0;

INSERT INTO shift_snapshot_items(shift_id,kind,position,document_id,item)
SELECT s.id,collection.key,entry.ordinality,(entry.value->>'id')::uuid,entry.value
FROM shifts s
CROSS JOIN LATERAL jsonb_each(s.snapshot) collection
CROSS JOIN LATERAL jsonb_array_elements(collection.value) WITH ORDINALITY entry;

ALTER TABLE shifts DROP COLUMN snapshot;
CREATE INDEX assets_organization_time_idx ON assets(organization_id,created_at DESC,id);

INSERT INTO schema_migrations(name) VALUES ('360-shift-snapshot-items.sql');
\endif

-- The caller inserts the shift and captures its open documents in one transaction.
-- Sample at most one extra row per source and check the total before encoding items.
CREATE OR REPLACE FUNCTION capture_shift_snapshot(p_shift uuid, p_org uuid, p_district uuid)
RETURNS boolean LANGUAGE sql VOLATILE AS $$
    WITH docs AS MATERIALIZED (
        (SELECT 'incidents' AS kind,id,title,status,version,created_at FROM incidents
         WHERE organization_id=p_org AND district_id=p_district AND status<>'resolved' LIMIT 1001)
        UNION ALL
        (SELECT 'workorders',id,title,status,version,created_at FROM workorders
         WHERE organization_id=p_org AND district_id=p_district AND status NOT IN ('closed','cancelled') LIMIT 1001)
        UNION ALL
        (SELECT 'switching',id,title,status,version,created_at FROM switching_programs
         WHERE organization_id=p_org AND district_id=p_district AND status NOT IN ('completed','cancelled') LIMIT 1001)
    ), budget AS (
        SELECT count(*)<=1000 AND coalesce(sum(octet_length(title)),0)<=1048576 AS fits FROM docs
    ), saved AS (
        INSERT INTO shift_snapshot_items(shift_id,kind,position,document_id,item)
        SELECT p_shift,kind,row_number() OVER (PARTITION BY kind ORDER BY created_at,id),id,
               jsonb_build_object('id',id,'title',title,'status',status,'version',version)
        FROM docs WHERE (SELECT fits FROM budget)
    )
    SELECT fits FROM budget
$$;

-- Check assignments before counting page rows. Include an oversized historical
-- item on its own page so it remains readable without multiplying its cost.
CREATE OR REPLACE FUNCTION shift_snapshot_page(p_shift uuid, p_org uuid, p_district uuid, p_crew uuid,
                                               p_kind text, p_position bigint, p_limit integer)
RETURNS jsonb LANGUAGE sql STABLE AS $$
    WITH candidates AS MATERIALIZED (
        SELECT s.kind,s.position,s.item_bytes FROM shift_snapshot_items s
        WHERE s.shift_id=p_shift AND (s.kind,s.position)>(p_kind,p_position)
          AND (p_crew IS NULL OR s.kind<>'workorders' OR EXISTS (
              SELECT FROM workorders w WHERE w.id=s.document_id AND w.organization_id=p_org
                AND w.district_id=p_district AND w.assignee_id=p_crew))
        ORDER BY s.kind,s.position LIMIT p_limit+1
    ), ranked AS (
        SELECT *,row_number() OVER w AS n,sum(item_bytes) OVER w AS bytes
        FROM candidates WINDOW w AS (ORDER BY kind,position)
    ), page AS MATERIALIZED (
        SELECT kind,position FROM ranked WHERE n<=p_limit AND (n=1 OR bytes<=131072)
    ), groups AS (
        SELECT page.kind,jsonb_agg(s.item ORDER BY page.position) AS items FROM page
        JOIN shift_snapshot_items s ON s.shift_id=p_shift AND s.kind=page.kind AND s.position=page.position
        GROUP BY page.kind
    )
    SELECT jsonb_build_object('snapshot','{"incidents":[],"workorders":[],"switching":[]}'::jsonb ||
                              coalesce((SELECT jsonb_object_agg(kind,items) FROM groups),'{}')) ||
           CASE WHEN (SELECT count(*) FROM candidates)>(SELECT count(*) FROM page)
             THEN jsonb_build_object('next_cursor',(SELECT kind||'|'||position FROM page
                                                     ORDER BY kind DESC,position DESC LIMIT 1))
             ELSE '{}'::jsonb END
$$;
