CREATE OR REPLACE PROCEDURE restoration_task_action(m jsonb, plan_id uuid, task_id uuid, b jsonb, OUT result
    jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    t jsonb;
    c jsonb;
    action text=required_text(b,'action',40);
    uid uuid=(m->>'user_id')::uuid;
    operation_id uuid=(b->>'command_id')::uuid;
    message text='';
    progress_value integer;
    r record;
    item jsonb;
    qty numeric;
    usage jsonb='[]';
    seen uuid[]='{}';
    rid uuid;
    checks text[];
    is_leader boolean;
    leader_name text;

BEGIN
    p=restoration_entity(m,'plans',plan_id,true);
    t=restoration_task(m,plan_id,task_id);
    PERFORM version(t,b);

    IF p->>'status'<>'active' THEN
        PERFORM fail(409,'plan_not_active','План ещё не запущен или уже закрыт');
    END IF;

    IF t->>'crew_id' IS NULL THEN
        PERFORM fail(409,'crew_missing');
    END IF;

    c=restoration_entity(m,'crews',(t->>'crew_id')::uuid);
    is_leader=c->>'leader_id'=uid::text AND m->'roles' ? 'crew_lead';

    IF action IN ('accept','reject_report') THEN
        PERFORM require_role(m,'dispatcher','senior_dispatcher');

        IF uid::text=c->>'leader_id' OR t->'previous_leader_ids' ? uid::text OR uid::text=t->>'reported_by' THEN
            PERFORM fail(403,'independent_acceptance','Отчёт принимает другой диспетчер');
        END IF;

    ELSIF NOT is_leader THEN
        PERFORM require_role(m,'dispatcher','senior_dispatcher');
    END IF;

    IF action='start' THEN
        IF t->>'status'<>'pending' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        IF now()<(t->>'planned_start')::timestamptz THEN
            PERFORM fail(409,'too_early');
        END IF;

        IF EXISTS(SELECT 1 FROM restoration_dependencies d JOIN restoration_tasks pred ON
            pred.id=d.predecessor_id
            WHERE d.task_id=$3 AND pred.status<>'completed') THEN
            PERFORM fail(409,'dependencies_incomplete',
                'Не приняты предшествующие работы');
        END IF;

        IF c->>'status'<>'ready' OR now()<(c->>'available_from')::timestamptz OR
            now()>=(c->>'available_until')::timestamptz THEN
            PERFORM fail(409,'crew_unavailable');
        END IF;

        leader_name=restoration_locked_leader_name((c->>'organization_id')::uuid,
            (c->>'district_id')::uuid,(c->>'leader_id')::uuid);
        IF leader_name IS NULL THEN
            PERFORM fail(409,'crew_leader_inactive','Назначьте действующего руководителя бригады в этом районе');
        END IF;

        -- Running work keeps its resource even after the nominal end of a slot.
        IF EXISTS(SELECT 1 FROM restoration_tasks other JOIN restoration_plans op ON op.id=other.plan_id
            WHERE other.id<>task_id AND op.organization_id=(m->>'organization_id')::uuid
              AND other.status IN ('running','blocked','review')
              AND (other.crew_id=(t->>'crew_id')::uuid OR other.vehicle_id=(t->>'vehicle_id')::uuid)) THEN
            PERFORM fail(409,'resource_busy','Ресурс ещё занят незавершённой работой');
        END IF;

        IF t->>'vehicle_id' IS NOT NULL AND NOT EXISTS(SELECT 1 FROM restoration_vehicles v
            WHERE v.id=(t->>'vehicle_id')::uuid AND v.status='ready' AND v.inspection_due>=current_date) THEN
            PERFORM fail(409,'vehicle_unavailable');
        END IF;

        checks=restoration_strings(b,'safety_confirmed');

        IF to_jsonb(checks) IS DISTINCT FROM t->'safety_checklist' THEN
            PERFORM fail(409,'safety_incomplete','Подтвердите каждый пункт допуска в указанном порядке');
        END IF;

        UPDATE restoration_tasks SET version=version+1,status='running',started_at=now(),
            crew_at_start=jsonb_build_object('name',c->'name','leader_id',c->'leader_id',
                'leader_name',leader_name,'headcount',c->'headcount'),
            safety_confirmed=to_jsonb(checks) WHERE id=task_id;
        message='Работа начата, допуск подтверждён';

    ELSIF action='progress' THEN
        IF t->>'status'<>'running' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        progress_value=restoration_number(b,'progress',0,99);

        IF progress_value<(t->>'progress')::integer THEN
            PERFORM fail(409,'progress_regression');
        END IF;

        message=required_text(b,'comment',4000);
        UPDATE restoration_tasks SET version=version+1,progress=progress_value WHERE id=task_id;

    ELSIF action='block' THEN
        IF t->>'status'<>'running' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        message=required_text(b,'comment',4000);
        UPDATE restoration_tasks SET version=version+1,status='blocked',block_reason=message WHERE id=task_id;

    ELSIF action='resume' THEN
        IF t->>'status'<>'blocked' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        message=required_text(b,'comment',4000);
        UPDATE restoration_tasks SET version=version+1,status='running',block_reason='' WHERE id=task_id;

    ELSIF action='report' THEN
        IF t->>'status'<>'running' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        message=required_text(b,'comment',10000);

        IF jsonb_typeof(b->'consumption') IS DISTINCT FROM 'array' OR jsonb_array_length(b->'consumption')>50
            THEN
            PERFORM fail(400,'invalid_consumption');
        END IF;

        FOR item IN SELECT * FROM jsonb_array_elements(b->'consumption') LOOP
            rid=(item->>'requirement_id')::uuid;
            SELECT * INTO r FROM restoration_requirements n WHERE n.id=rid AND n.task_id=$3;

            IF NOT FOUND OR rid=ANY(seen) THEN
                PERFORM fail(400,'invalid_consumption');
            END IF;

            qty=restoration_number(item,'quantity',0,r.reserved,3);
            usage=usage||jsonb_build_array(jsonb_build_object('requirement_id',rid,'quantity',qty));
            seen=array_append(seen,rid);
        END LOOP;

        IF cardinality(seen)<>(SELECT count(*) FROM restoration_requirements n WHERE n.task_id=$3) THEN
            PERFORM fail(400,'incomplete_consumption',
                'Укажите фактический расход каждого материала, включая нулевой');
        END IF;

        -- Legacy running tasks have no reservation-time labels. Freeze the
        -- directory fallback when their first report is handed to dispatch.
        UPDATE restoration_requirements n SET resource_labels=restoration_stock_labels(n.warehouse_id,n.material_id)
          WHERE n.task_id=$3 AND n.resource_labels IS NULL;
        UPDATE restoration_tasks SET version=version+1,status='review',progress=100,
            completion_report=message,material_usage=usage,reported_by=uid,finished_at=now()
            WHERE id=task_id;

    ELSIF action='reject_report' THEN
        IF t->>'status'<>'review' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        message=required_text(b,'comment',4000);
        UPDATE restoration_tasks SET version=version+1,status='running',progress=95,
            finished_at=NULL WHERE id=task_id;

    ELSIF action='accept' THEN
        IF t->>'status'<>'review' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        message=optional_text(b,'comment',4000);

        FOR item IN SELECT * FROM jsonb_array_elements(t->'material_usage') LOOP
            rid=(item->>'requirement_id')::uuid;
            qty=(item->>'quantity')::numeric;
            SELECT * INTO r FROM restoration_requirements n WHERE n.id=rid AND n.task_id=$3;

            IF qty>0 THEN
                CALL restoration_stock_delta(m,r.warehouse_id,r.material_id,plan_id,task_id,
                    'consume',qty,-qty,-qty,'Принятие отчёта',operation_id);
            END IF;

            IF r.reserved>qty THEN
                CALL restoration_stock_delta(m,r.warehouse_id,r.material_id,plan_id,task_id,
                    'release',r.reserved-qty,0,qty-r.reserved,'Возврат неиспользованного резерва',
                        operation_id);
            END IF;

            UPDATE restoration_requirements SET reserved=0,consumed=qty WHERE id=rid;
        END LOOP;

        UPDATE restoration_tasks SET version=version+1,status='completed',accepted_by=uid,
            accepted_at=now() WHERE id=task_id;

    ELSE
        PERFORM fail(400,'invalid_action');
    END IF;

    CALL restoration_touch(plan_id,false);
    CALL restoration_note(m,plan_id,task_id,'task_'||action,message,
        jsonb_build_object('previous_status',t->>'status','progress',b->'progress'));

    result=restoration_detail(m,plan_id);
END $$;

