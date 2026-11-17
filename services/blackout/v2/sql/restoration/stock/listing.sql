CREATE OR REPLACE FUNCTION restoration_stock_list(m jsonb, q jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    rows jsonb;
    did uuid=nullif(q->>'district_id','')::uuid;
    wid uuid=nullif(q->>'warehouse_id','')::uuid;
    mid uuid=nullif(q->>'material_id','')::uuid;
    below_only boolean=q->>'below_minimum'='true';

BEGIN
    IF did IS NOT NULL THEN
        PERFORM district(m,did);
    END IF;

    IF wid IS NOT NULL THEN
        PERFORM restoration_entity(m,'warehouses',wid);
    END IF;

    IF mid IS NOT NULL THEN
        PERFORM restoration_entity(m,'materials',mid);
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO rows FROM (
        SELECT w.id AS warehouse_id,w.name AS warehouse_name,w.district_id,n.id AS material_id,n.sku,n.name,
            n.unit,
            n.minimum_stock,n.unit_cost,coalesce(s.on_hand,0) AS on_hand,coalesce(s.reserved,0) AS reserved,
            coalesce(s.on_hand-s.reserved,0) AS available,coalesce(s.version,0) AS version,
            coalesce(s.on_hand-s.reserved,0)<n.minimum_stock AS below_minimum,
            coalesce(s.on_hand,0)*n.unit_cost AS value
        FROM restoration_warehouses w JOIN restoration_materials n
          ON n.organization_id=w.organization_id AND n.district_id=w.district_id
        LEFT JOIN restoration_stock s ON s.warehouse_id=w.id AND s.material_id=n.id
        WHERE w.organization_id=(m->>'organization_id')::uuid AND visible(m,w.district_id)
          AND (did IS NULL OR w.district_id=did) AND (wid IS NULL OR w.id=wid) AND (mid IS NULL OR n.id=mid)
          AND w.active AND n.active
          AND (below_only IS NOT TRUE OR coalesce(s.on_hand-s.reserved,0)<n.minimum_stock)
        ORDER BY w.name,n.name,w.id,n.id LIMIT 1000
    ) r;

    RETURN jsonb_build_object('items',rows,'limit',1000);
END $$;

