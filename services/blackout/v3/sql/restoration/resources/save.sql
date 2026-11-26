CREATE OR REPLACE PROCEDURE restoration_resource_save(m jsonb, kind text, entity_id uuid, b jsonb, OUT result
    jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    old jsonb;
    did uuid;
    oid uuid=(m->>'organization_id')::uuid;
    rid uuid=coalesce(entity_id,
    portal.uuid7());
    person_id uuid;
    previous_leader uuid;
    title text;
    state text;
    start_time timestamptz;
    end_time timestamptz;
    tags text[];
    count_people integer;
    amount numeric;
    cost numeric;
    is_active boolean;
    previous_leader_inactive boolean=false;
    details jsonb='{}';
    assignment record;

BEGIN
    PERFORM require_role(m,'org_admin','engineer','dispatcher','senior_dispatcher');

    IF entity_id IS NOT NULL THEN
        old=restoration_entity(m,kind,entity_id,true);
        PERFORM version(old,b);
        did=(old->>'district_id')::uuid;

        IF b ? 'district_id' AND b->>'district_id'<>did::text THEN
            PERFORM fail(400,'district_immutable','Создайте отдельный ресурс в другом районе');
        END IF;

    ELSE
        did=district(m,(b->>'district_id')::uuid);
    END IF;

    title=required_text(b,'name',160);

    IF kind='crews' THEN
        person_id=person(m,did,(b->>'leader_id')::uuid,'crew_lead');
        IF restoration_locked_leader_name(oid,did,person_id) IS NULL THEN
            PERFORM fail(409,'crew_leader_inactive','Назначьте действующего руководителя бригады в этом районе');
        END IF;
        previous_leader=(old->>'leader_id')::uuid;
        IF person_id<>previous_leader THEN
            previous_leader_inactive=restoration_locked_leader_name(oid,did,previous_leader) IS NULL;
            details=jsonb_build_object('previous_leader_id',previous_leader,'leader_id',person_id,
                'previous_leader_inactive',previous_leader_inactive);
        END IF;
        tags=restoration_strings(b,'skills');
        count_people=restoration_number(b,'headcount',1,100);
        start_time=(b->>'available_from')::timestamptz;
        end_time=(b->>'available_until')::timestamptz;

        IF start_time IS NULL OR end_time IS NULL OR end_time<=start_time OR end_time-start_time>interval
            '366 days' THEN
            PERFORM fail(400,'invalid_schedule','Укажите период доступности бригады до одного года');
        END IF;

        state=coalesce(b->>'status','ready');

        -- Approved assignments remain meaningful after editing a resource. An
        -- operator must recall the plan before removing promised availability.
        IF entity_id IS NOT NULL AND EXISTS(
            SELECT 1 FROM restoration_tasks t JOIN restoration_plans p ON p.id=t.plan_id
            WHERE t.crew_id=entity_id AND p.status IN ('approved','active') AND t.status NOT IN ('completed',
                'cancelled')
              AND (state<>'ready' OR start_time>t.planned_start OR end_time<t.planned_end
                   OR NOT t.required_skills<@tags
                   OR (person_id<>previous_leader AND NOT previous_leader_inactive))
        ) THEN
            PERFORM fail(409,'resource_committed','Бригада назначена в утверждённый план');
        END IF;

        INSERT INTO restoration_crews(id,organization_id,district_id,name,leader_id,skills,headcount,
            available_from,available_until,status,notes)
        VALUES(rid,oid,did,title,person_id,tags,count_people,start_time,end_time,state,optional_text(b,
            'notes',4000))
        ON CONFLICT(id) DO UPDATE SET name=excluded.name,leader_id=excluded.leader_id,skills=excluded.skills,
            headcount=excluded.headcount,available_from=excluded.available_from,
                available_until=excluded.available_until,
            status=excluded.status,notes=excluded.notes,version=restoration_crews.version+1
        RETURNING to_jsonb(restoration_crews) INTO result;

        IF previous_leader_inactive THEN
            -- Preserve independent acceptance across handovers, including for
            -- legacy work whose original roster was never recorded.
            FOR assignment IN
                UPDATE restoration_tasks SET version=version+1,
                    previous_leader_ids=array_append(array_remove(previous_leader_ids,previous_leader),previous_leader)
                WHERE crew_id=rid AND status IN ('running','blocked','review')
                RETURNING id,plan_id
            LOOP
                CALL restoration_touch(assignment.plan_id,false);
                CALL restoration_note(m,assignment.plan_id,assignment.id,'crew_leader_changed',
                    'Назначен новый руководитель бригады',details);
            END LOOP;
        END IF;

    ELSIF kind='vehicles' THEN
        state=coalesce(b->>'status','ready');

        IF (b->>'inspection_due')::date IS NULL THEN
            PERFORM fail(400,'inspection_required');
        END IF;

        IF entity_id IS NOT NULL AND EXISTS(
            SELECT 1 FROM restoration_tasks t JOIN restoration_plans p ON p.id=t.plan_id
            WHERE t.vehicle_id=entity_id AND p.status IN ('approved','active') AND t.status NOT IN
                ('completed','cancelled')
              AND (state<>'ready' OR (b->>'inspection_due')::date<t.planned_end::date)
        ) THEN
            PERFORM fail(409,'resource_committed','Техника назначена в утверждённый план');
        END IF;

        INSERT INTO restoration_vehicles(id,organization_id,district_id,name,registration,kind,capacity,
            status,inspection_due,notes)
        VALUES(rid,oid,did,title,required_text(b,'registration',40),required_text(b,'kind',40),
            restoration_number(b,'capacity',0,1000000,3),state,(b->>'inspection_due')::date,optional_text(b,
                'notes',4000))
        ON CONFLICT(id) DO UPDATE SET name=excluded.name,registration=excluded.registration,
            kind=excluded.kind,
            capacity=excluded.capacity,status=excluded.status,inspection_due=excluded.inspection_due,
            notes=excluded.notes,version=restoration_vehicles.version+1
        RETURNING to_jsonb(restoration_vehicles) INTO result;

    ELSIF kind='materials' THEN
        amount=restoration_number(b,'minimum_stock',0,100000000,3);
        cost=restoration_number(b,'unit_cost',0,100000000,2);

        IF jsonb_typeof(b->'active') IS DISTINCT FROM 'boolean' THEN
            PERFORM fail(400,'invalid_input');
        END IF;

        is_active=(b->>'active')::boolean;

        IF old IS NOT NULL AND (b->>'unit'<>old->>'unit') THEN
            PERFORM fail(409,'unit_immutable');
        END IF;

        IF NOT is_active AND EXISTS(SELECT 1 FROM restoration_stock s WHERE s.material_id=rid AND
            s.reserved>0) THEN
            PERFORM fail(409,'resource_committed','Материал зарезервирован');
        END IF;

        INSERT INTO restoration_materials(id,organization_id,district_id,sku,name,unit,minimum_stock,
            unit_cost,active)
        VALUES(rid,oid,did,required_text(b,'sku',60),title,required_text(b,'unit',20),amount,cost,is_active)
        ON CONFLICT(id) DO UPDATE SET sku=excluded.sku,name=excluded.name,
            minimum_stock=excluded.minimum_stock,
            unit_cost=excluded.unit_cost,active=excluded.active,version=restoration_materials.version+1
        RETURNING to_jsonb(restoration_materials) INTO result;

    ELSIF kind='warehouses' THEN
        person_id=person(m,did,(b->>'keeper_id')::uuid);

        IF jsonb_typeof(b->'active') IS DISTINCT FROM 'boolean' THEN
            PERFORM fail(400,'invalid_input');
        END IF;

        is_active=(b->>'active')::boolean;

        IF NOT is_active AND EXISTS(SELECT 1 FROM restoration_stock s WHERE s.warehouse_id=rid AND
            s.reserved>0) THEN
            PERFORM fail(409,'resource_committed','На складе есть действующие резервы');
        END IF;

        INSERT INTO restoration_warehouses(id,organization_id,district_id,name,address,keeper_id,active)
        VALUES(rid,oid,did,title,optional_text(b,'address',500),person_id,is_active)
        ON CONFLICT(id) DO UPDATE SET name=excluded.name,address=excluded.address,
            keeper_id=excluded.keeper_id,
            active=excluded.active,version=restoration_warehouses.version+1
        RETURNING to_jsonb(restoration_warehouses) INTO result;

    ELSE
        PERFORM fail(404,'not_found');
    END IF;

    CALL audit_event(m,did,'restoration_'||kind,rid,CASE WHEN old IS NULL THEN 'created' ELSE 'updated' END,details);
END $$;

