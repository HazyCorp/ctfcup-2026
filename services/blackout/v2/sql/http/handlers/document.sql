CREATE OR REPLACE PROCEDURE gateway_document(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    method text=req->>'method';
    b jsonb=coalesce(req->'body','{}');
    q jsonb=coalesce(req->'query','{}');
    oid uuid=(m->>'organization_id')::uuid;
    r jsonb;
    kind text=req->>'_kind';
    eid uuid=nullif(req->>'_id','')::uuid;
    action text=nullif(req->>'_action','');

BEGIN
    IF eid IS NULL THEN
        IF method='GET' THEN
            IF kind='topology' THEN
                r=list_topology(m,coalesce(q->>'status'='published',false));
            ELSIF kind IN ('asset','shift') THEN
                r=document_page(m,kind,q);
            ELSE
                r=list_entities(m,kind,q->>'q');
            END IF;

        ELSIF method='POST' THEN
            CALL create_document(m,kind,b,r);

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

        result=response(r,CASE method WHEN 'POST' THEN 201 ELSE 200 END);

    ELSIF action IS NULL THEN
        IF method='GET' THEN
            r=entity(m,kind,eid);

            IF kind='workorder' THEN
                r=r||jsonb_build_object('asset_ids',(SELECT coalesce(jsonb_agg(asset_id ORDER BY asset_id),
                    '[]') FROM workorder_assets WHERE workorder_id=eid),
            'history',(SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY created_at,id),'[]') FROM
                workflow_history t WHERE organization_id=oid AND entity_type=kind AND entity_id=eid));
            ELSIF kind='topology' THEN
                r=canonical_topology(r,true);
            ELSIF kind='shift' THEN
                r=shift_detail(m,r,q);
            END IF;

        ELSIF method='PUT' THEN
            CALL update_document(m,kind,eid,b,r);

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

        result=response(r);

    ELSIF action='actions' AND method='POST' AND kind IN ('workorder','switching','planned_outage') THEN
        CALL enqueue_command(m,kind,eid,b,r);

        result=response(r,202);

    ELSIF method='POST' AND ((action='approve' AND kind='switching') OR (action='publish' AND kind='topology')
        OR (action='accept' AND kind='shift')) THEN
        CALL approve_document(m,kind,eid,b,r);

        result=response(r);

    ELSIF method='POST' AND kind='topology' AND action='impact' THEN
        result=response(topology_impact(m,eid,b));

    ELSE
        PERFORM fail(405,'method_not_allowed');
    END IF;
END $$;
