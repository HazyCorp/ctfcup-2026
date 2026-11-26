CREATE OR REPLACE FUNCTION restoration_ledger_list(m jsonb, q jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    rows jsonb;
    wid uuid=nullif(q->>'warehouse_id','')::uuid;
    mid uuid=nullif(q->>'material_id','')::uuid;
    pid uuid=nullif(q->>'plan_id','')::uuid;
    before_time timestamptz=coalesce(nullif(q->>'before',
    '')::timestamptz,'infinity');
    before_id uuid=coalesce(nullif(q->>'before_id','')::uuid,'ffffffff-ffff-ffff-ffff-ffffffffffff');

BEGIN
    IF wid IS NOT NULL THEN
        PERFORM restoration_entity(m,'warehouses',wid);
    END IF;

    IF mid IS NOT NULL THEN
        PERFORM restoration_entity(m,'materials',mid);
    END IF;

    IF pid IS NOT NULL THEN
        PERFORM restoration_entity(m,'plans',pid);
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO rows FROM (
        SELECT l.*,coalesce(l.resource_labels->>'warehouse_name',w.name) AS warehouse_name,
            coalesce(l.resource_labels->>'material_name',n.name) AS material_name,
            coalesce(l.resource_labels->>'sku',n.sku) AS sku,coalesce(l.resource_labels->>'unit',n.unit) AS unit,
            l.resource_labels IS NULL AS labels_from_directory,u.display_name AS actor_name,
            peer.warehouse_id AS peer_warehouse_id,
            coalesce(peer.resource_labels->>'warehouse_name',pw.name) AS peer_warehouse_name,
            peer.id IS NOT NULL AND peer.resource_labels IS NULL AS peer_labels_from_directory
        FROM restoration_ledger l JOIN restoration_warehouses w ON w.id=l.warehouse_id
          JOIN restoration_materials n ON n.id=l.material_id JOIN users u ON u.id=l.actor_id
          LEFT JOIN restoration_ledger peer ON peer.kind IN ('transfer_in','transfer_out')
            AND peer.kind=CASE l.kind WHEN 'transfer_out' THEN 'transfer_in' WHEN 'transfer_in' THEN 'transfer_out' END
            AND (peer.organization_id,peer.actor_id,peer.operation_id,peer.material_id,peer.district_id)=
                (l.organization_id,l.actor_id,l.operation_id,l.material_id,l.district_id)
          LEFT JOIN restoration_warehouses pw ON pw.id=peer.warehouse_id
        WHERE l.organization_id=(m->>'organization_id')::uuid AND visible(m,l.district_id)
          AND (wid IS NULL OR l.warehouse_id=wid) AND (mid IS NULL OR l.material_id=mid)
          AND (pid IS NULL OR l.plan_id=pid) AND (l.created_at,l.id)<(before_time,before_id)
        ORDER BY l.created_at DESC,l.id DESC LIMIT 200
    ) r;

    RETURN jsonb_build_object('items',rows,'limit',200,'next',CASE WHEN jsonb_array_length(rows)=200
        THEN jsonb_build_object('before',rows->199->>'created_at','before_id',rows->199->>'id') ELSE NULL
            END);
END $$;

