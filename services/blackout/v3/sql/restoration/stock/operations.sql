CREATE OR REPLACE PROCEDURE restoration_stock_operation(m jsonb, b jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    wh jsonb;
    material jsonb;
    target jsonb;
    qty numeric;
    action text=required_text(b,'action',40);
    wid uuid=(b->>'warehouse_id')::uuid;
    mid uuid=(b->>'material_id')::uuid;
    destination uuid=nullif(b->>'destination_id','')::uuid;
    operation_id uuid=(b->>'command_id')::uuid;
    ref text=required_text(b,'reference',500);

BEGIN
    PERFORM require_role(m,'org_admin','engineer','dispatcher','senior_dispatcher');
    wh=restoration_entity(m,'warehouses',wid,true);
    material=restoration_entity(m,'materials',mid,true);

    IF wh->>'district_id'<>material->>'district_id' THEN
        PERFORM fail(400,'district_mismatch');
    END IF;

    IF wh->>'active'<>'true' OR material->>'active'<>'true' THEN
        PERFORM fail(409,'resource_inactive');
    END IF;

    qty=restoration_number(b,'quantity',0.001,100000000,3);

    IF action='receipt' THEN
        CALL restoration_stock_delta(m,wid,mid,NULL,NULL,'receipt',qty,qty,0,ref,operation_id);

    ELSIF action='writeoff' THEN
        PERFORM require_role(m,'org_admin','senior_dispatcher');

        CALL restoration_stock_delta(m,wid,mid,NULL,NULL,'writeoff',qty,-qty,0,ref,operation_id);

    ELSIF action='transfer' THEN
        IF destination=wid THEN
            PERFORM fail(400,'same_warehouse');
        END IF;

        target=restoration_entity(m,'warehouses',destination,true);

        IF target->>'district_id'<>wh->>'district_id' THEN
            PERFORM fail(400,'district_mismatch');
        END IF;

        IF target->>'active'<>'true' THEN
            PERFORM fail(409,'resource_inactive');
        END IF;

        CALL restoration_stock_delta(m,wid,mid,NULL,NULL,'transfer_out',qty,-qty,0,ref,operation_id);
        CALL restoration_stock_delta(m,destination,mid,NULL,NULL,'transfer_in',qty,qty,0,ref,operation_id);

    ELSE
        PERFORM fail(400,'invalid_action');
    END IF;

    CALL audit_event(m,(wh->>'district_id')::uuid,'restoration_stock',wid,action,
        jsonb_build_object('material_id',mid,'quantity',qty,'destination_id',destination,'operation_id',
            operation_id));

    SELECT to_jsonb(s)||jsonb_build_object('operation_id',operation_id) INTO result
      FROM restoration_stock s WHERE s.warehouse_id=wid AND s.material_id=mid;
END $$;

