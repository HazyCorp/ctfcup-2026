CREATE OR REPLACE FUNCTION restoration_stock_list(m jsonb, q jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    rows jsonb;
    size integer=page_size(q,1000,1000);
    position jsonb;
    after_warehouse uuid;
    after_material uuid;
    boundary jsonb;
    did uuid=nullif(q->>'district_id','')::uuid;
    wid uuid=nullif(q->>'warehouse_id','')::uuid;
    mid uuid=nullif(q->>'material_id','')::uuid;
    below_only boolean=q->>'below_minimum'='true';

BEGIN
    IF q->>'cursor' IS NOT NULL THEN
        BEGIN
            position=(q->>'cursor')::jsonb;
            IF jsonb_typeof(position) IS DISTINCT FROM 'array' OR jsonb_array_length(position)<>4
               OR jsonb_typeof(position->0) IS DISTINCT FROM 'string'
               OR jsonb_typeof(position->1) IS DISTINCT FROM 'string'
               OR length(position->>0)>160 OR length(position->>1)>160
               OR jsonb_typeof(position->2) IS DISTINCT FROM 'string'
               OR jsonb_typeof(position->3) IS DISTINCT FROM 'string' THEN
                PERFORM fail(400,'invalid_cursor');
            END IF;
            after_warehouse=(position->>2)::uuid;
            after_material=(position->>3)::uuid;
        EXCEPTION WHEN invalid_text_representation THEN
            PERFORM fail(400,'invalid_cursor');
        END;
    END IF;

    IF did IS NOT NULL THEN
        PERFORM district(m,did);
    END IF;

    IF wid IS NOT NULL THEN
        PERFORM restoration_entity(m,'warehouses',wid);
    END IF;

    IF mid IS NOT NULL THEN
        PERFORM restoration_entity(m,'materials',mid);
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(r) ORDER BY warehouse_name,name,warehouse_id,material_id),'[]') INTO rows FROM (
        SELECT w.id AS warehouse_id,w.name AS warehouse_name,w.district_id,n.id AS material_id,n.sku,n.name,
            w.active AS warehouse_active,n.active AS material_active,
            n.unit,
            n.minimum_stock,n.unit_cost,coalesce(s.on_hand,0) AS on_hand,coalesce(s.reserved,0) AS reserved,
            coalesce(s.on_hand-s.reserved,0) AS available,coalesce(s.version,0) AS version,
            w.active AND n.active AND coalesce(s.on_hand-s.reserved,0)<n.minimum_stock AS below_minimum,
            coalesce(s.on_hand,0)*n.unit_cost AS value
        FROM restoration_warehouses w JOIN restoration_materials n
          ON n.organization_id=w.organization_id AND n.district_id=w.district_id
        LEFT JOIN restoration_stock s ON s.warehouse_id=w.id AND s.material_id=n.id
        WHERE w.organization_id=(m->>'organization_id')::uuid AND visible(m,w.district_id)
          AND (did IS NULL OR w.district_id=did) AND (wid IS NULL OR w.id=wid) AND (mid IS NULL OR n.id=mid)
          AND ((w.active AND n.active) OR s.warehouse_id IS NOT NULL)
          AND (below_only IS NOT TRUE OR (w.active AND n.active AND coalesce(s.on_hand-s.reserved,0)<n.minimum_stock))
          AND (position IS NULL OR (w.name,n.name,w.id,n.id)>
                (position->>0,position->>1,after_warehouse,after_material))
        ORDER BY w.name,n.name,w.id,n.id LIMIT size+1
    ) r;

    IF jsonb_array_length(rows)>size THEN
        boundary=rows->(size-1);
        RETURN jsonb_build_object('items',rows-size,'limit',size,'next_cursor',
            jsonb_build_array(boundary->'warehouse_name',boundary->'name',
                              boundary->'warehouse_id',boundary->'material_id')::text);
    END IF;
    RETURN jsonb_build_object('items',rows,'limit',size);
END $$;

