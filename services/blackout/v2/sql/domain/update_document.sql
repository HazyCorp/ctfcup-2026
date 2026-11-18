CREATE OR REPLACE PROCEDURE update_document(m jsonb, kind text, eid uuid, b jsonb, INOUT result jsonb)
    LANGUAGE plpgsql AS $$
DECLARE
    r jsonb;
    did uuid;
    starts timestamptz;
    ends timestamptz;

BEGIN
    IF kind IN ('asset','topology') THEN
        PERFORM require_role(m,'engineer');

    ELSE
        PERFORM require_role(m,'dispatcher','senior_dispatcher');
    END IF;

    r=entity(m,kind,eid,true);
    PERFORM version(r,b);
    did=(r->>'district_id')::uuid;

    IF kind='asset' THEN
        IF b ? 'voltage_kv' THEN
            IF b ? 'parameters' OR jsonb_typeof(b->'voltage_kv') <> 'number' THEN
                PERFORM fail(400,'invalid_input','Передайте либо parameters, либо числовое voltage_kv');
            END IF;
            b=jsonb_set(b,'{parameters}',jsonb_set(r->'parameters','{voltage_kv}',b->'voltage_kv'));
        END IF;
        b=jsonb_build_object('designation',r->'designation','type',r->'type','restrictions',r->'restrictions') || b;
    END IF;
    b=validated_document(m,kind,did,b);

    IF b->>'district_id'<>did::text OR (kind='incident' AND b->'district_id'='null'::jsonb) THEN
        PERFORM fail(400,'district_fixed');
    END IF;

    IF kind='asset' THEN
        IF b ? 'parameters' AND b->'parameters' IS DISTINCT FROM r->'parameters' THEN
            PERFORM check_asset_parameters(b->'parameters');
        END IF;
        IF b->>'type'<>r->>'type' AND b->>'type'<>'switch' AND EXISTS (
            SELECT 1 FROM asset_reservations WHERE organization_id=(m->>'organization_id')::uuid
                AND asset_id=eid AND entity_type='switching' AND active) THEN
            PERFORM fail(409,'equipment_conflict');
        END IF;
        UPDATE assets SET designation=CASE WHEN b->'designation'=r->'designation' THEN assets.designation
                                      ELSE required_text(b,'designation',120) END,
            type=b->>'type',parameters=coalesce(b->'parameters',
            assets.parameters),restrictions=optional_text(b,'restrictions',5000),version=assets.version+1,updated_at=now()
            WHERE id=eid RETURNING to_jsonb(assets) INTO result;

    ELSIF kind='incident' THEN
        IF b ? 'asset_id' AND (b->>'asset_id')::uuid IS DISTINCT FROM (r->>'asset_id')::uuid THEN
            PERFORM fail(400,'asset_fixed','Оборудование зарегистрированной аварии изменить нельзя');
        END IF;
        IF coalesce(b->>'status','') NOT IN ('open','in_progress','resolved') THEN
            PERFORM fail(400,'invalid_status');
        END IF;

        UPDATE incidents SET title=b->>'title',description=optional_text(b,'description',10000),
            priority=b->>'priority',status=b->>'status',responsible_id=(b->>'responsible_id')::uuid,
            affected_consumers=coalesce((b->>'affected_consumers')::integer,0),
            expected_restoration_at=(b->>'expected_restoration_at')::timestamptz,version=incidents.version+1,
            updated_at=now() WHERE id=eid RETURNING to_jsonb(incidents) INTO result;

    ELSIF kind='switching' THEN
        IF r->>'status' NOT IN ('draft','approved') OR r->>'pending_command' IS NOT NULL THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        starts=coalesce((b->>'scheduled_start')::timestamptz,now());
        ends=coalesce((b->>'scheduled_end')::timestamptz,starts+interval '1 day');

        IF ends<=starts THEN
            PERFORM fail(400,'invalid_schedule');
        END IF;

        UPDATE switching_programs SET title=b->>'title',steps=b->'steps',scheduled_start=starts,
            scheduled_end=ends,author_id=(m->>'user_id')::uuid,status='draft',approved_version=NULL,
            approved_by=NULL,approved_at=NULL,version=switching_programs.version+1,updated_at=now() WHERE
            id=eid RETURNING to_jsonb(switching_programs) INTO result;

    ELSIF kind='topology' THEN
        IF r->>'status'<>'draft' THEN
            PERFORM fail(409,'immutable_topology');
        END IF;

        UPDATE topology_versions SET nodes=b->'nodes',edges=b->'edges',version=topology_versions.version+1
            WHERE id=eid RETURNING to_jsonb(topology_versions) INTO result;

    ELSE
        PERFORM fail(405,'method_not_allowed');
    END IF;

    CALL audit_event(m,did,kind,eid,'updated',jsonb_build_object('version',result->'version'));
END $$;
