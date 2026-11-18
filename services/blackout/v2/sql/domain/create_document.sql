CREATE OR REPLACE PROCEDURE create_document(m jsonb, kind text, b jsonb, INOUT result jsonb) LANGUAGE plpgsql
    AS $$
DECLARE
    oid uuid=(m->>'organization_id')::uuid;
    uid uuid=(m->>'user_id')::uuid;
    did uuid;
    eid uuid=portal.uuid7();
    starts timestamptz=coalesce((b->>'scheduled_start')::timestamptz,now());
    ends timestamptz;
    r jsonb;
    snap jsonb;

BEGIN
    IF kind IN ('asset','topology') THEN
        PERFORM require_role(m,'engineer');

    ELSE
        PERFORM require_role(m,'dispatcher','senior_dispatcher');
    END IF;

    did=district(m,(b->>'district_id')::uuid);
    b=validated_document(m,kind,did,b);
    ends=coalesce((b->>'scheduled_end')::timestamptz,starts+interval '1 day');

    IF ends<=starts THEN
        PERFORM fail(400,'invalid_schedule');
    END IF;

    IF kind='asset' THEN
        INSERT INTO assets(id,organization_id,district_id,designation,type,parameters,restrictions)
        VALUES(eid,oid,did,b->>'designation',b->>'type',coalesce(b->'parameters','{}'),optional_text(b,
            'restrictions',5000)) RETURNING to_jsonb(assets) INTO result;

    ELSIF kind='incident' THEN
        r=entity(m,'asset',(b->>'asset_id')::uuid);

        IF r->>'district_id'<>did::text THEN
            PERFORM fail(400,'district_mismatch');
        END IF;

        INSERT INTO incidents(id,organization_id,district_id,asset_id,title,description,priority,author_id,
            responsible_id,affected_consumers,expected_restoration_at)
        VALUES(eid,oid,did,(b->>'asset_id')::uuid,b->>'title',optional_text(b,'description',10000),
            b->>'priority',uid,(b->>'responsible_id')::uuid,coalesce((b->>'affected_consumers')::integer,0),
            (b->>'expected_restoration_at')::timestamptz) RETURNING to_jsonb(incidents) INTO result;

    ELSIF kind='switching' THEN
        INSERT INTO switching_programs(id,organization_id,district_id,title,author_id,steps,scheduled_start,
            scheduled_end)
        VALUES(eid,oid,did,b->>'title',uid,b->'steps',starts,ends) RETURNING to_jsonb(switching_programs) INTO
            result;

    ELSIF kind='topology' THEN
        INSERT INTO topology_versions(id,organization_id,district_id,author_id,nodes,edges)
        VALUES(eid,oid,did,uid,b->'nodes',b->'edges') RETURNING to_jsonb(topology_versions) INTO result;

    ELSIF kind='shift' THEN
        -- All three collections use the same statement snapshot.
        SELECT jsonb_build_object('incidents',(SELECT coalesce(jsonb_agg(jsonb_build_object('id',id,'title',
            title,'status',status,'version',version)),'[]') FROM incidents WHERE organization_id=oid AND
            district_id=did AND status<>'resolved'),
        'workorders',(SELECT coalesce(jsonb_agg(jsonb_build_object('id',id,'title',title,'status',status,
            'version',version)),'[]') FROM workorders WHERE organization_id=oid AND district_id=did AND status
            NOT IN ('closed','cancelled')),
        'switching',(SELECT coalesce(jsonb_agg(jsonb_build_object('id',id,'title',title,'status',status,
            'version',version)),'[]') FROM switching_programs WHERE organization_id=oid AND district_id=did
            AND status NOT IN ('completed','cancelled'))) INTO snap;

        INSERT INTO shifts(id,organization_id,district_id,outgoing_user_id,summary,snapshot) VALUES(eid,oid,
            did,uid,required_text(b,'summary',10000),snap) RETURNING to_jsonb(shifts) INTO result;

    ELSIF kind='workorder' THEN
        PERFORM person(m,did,(b->>'assignee_id')::uuid,'crew_lead');

        IF b->>'incident_id' IS NOT NULL THEN
            r=entity(m,'incident',(b->>'incident_id')::uuid,true);

            IF r->>'district_id'<>did::text THEN
                PERFORM fail(400,'district_mismatch');
            END IF;
        END IF;

        CALL reserve_assets(m,did,b->'asset_ids',kind,eid,starts,ends);
        INSERT INTO workorders(id,organization_id,district_id,incident_id,title,description,restrictions,
            author_id,assignee_id,scheduled_start,scheduled_end,workflow_id)
        VALUES(eid,oid,did,(b->>'incident_id')::uuid,b->>'title',optional_text(b,'description',10000),
            optional_text(b,'restrictions',5000),uid,(b->>'assignee_id')::uuid,starts,ends,
            'repair/'||oid||'/'||eid) RETURNING to_jsonb(workorders) INTO result;
        INSERT INTO workorder_assets SELECT oid,eid,value::uuid FROM jsonb_array_elements_text(b->'asset_ids')
            GROUP BY value;

        result=result||jsonb_build_object('asset_ids',b->'asset_ids');

    ELSIF kind='planned_outage' THEN
        IF b->>'scheduled_start' IS NULL OR b->>'scheduled_end' IS NULL THEN
            PERFORM fail(400,'invalid_schedule');
        END IF;

        CALL reserve_assets(m,did,b->'asset_ids',kind,eid,starts,ends);
        INSERT INTO planned_outages(id,organization_id,district_id,title,author_id,workflow_id,
            scheduled_start,scheduled_end,asset_ids)
        VALUES(eid,oid,did,b->>'title',uid,'planned_outage/'||oid||'/'||eid,starts,ends,b->'asset_ids')
            RETURNING to_jsonb(planned_outages) INTO result;

    ELSE
        PERFORM fail(404,'not_found');
    END IF;

    CALL audit_event(m,did,kind,eid,'created',jsonb_build_object('version',1));

    IF kind IN ('workorder','planned_outage') THEN
        CALL submit_event(oid,did,'workflow','start',jsonb_build_object('kind',kind,'id',eid));
    END IF;
END $$;
