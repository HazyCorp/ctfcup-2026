CREATE OR REPLACE FUNCTION restoration_write_task(m jsonb, plan_id uuid, task_id uuid, b jsonb)
RETURNS uuid
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    old jsonb;
    rid uuid=coalesce(task_id,portal.uuid7());
    did uuid;
    a jsonb;
    c jsonb;
    v jsonb;
    n jsonb;
    w jsonb;
    item jsonb;
    predecessor uuid;
    aid uuid=nullif(b->>'asset_id','')::uuid;
    cid uuid=nullif(b->>'crew_id','')::uuid;
    vid uuid=nullif(b->>'vehicle_id','')::uuid;
    starts timestamptz=(b->>'planned_start')::timestamptz;
    ends timestamptz;
    minutes integer;
    tags text[];
    safety text[];
    deps text[];
    requirement_id uuid;
    kept_requirements uuid[]='{}';

BEGIN
    p=restoration_editable(m,plan_id,b);
    did=(p->>'district_id')::uuid;

    IF task_id IS NOT NULL THEN
        old=restoration_task(m,plan_id,task_id);

    ELSIF (SELECT count(*) FROM restoration_tasks t WHERE t.plan_id=$2)>=100 THEN
        PERFORM fail(409,'task_limit','В плане допускается до 100 работ');
    END IF;

    minutes=restoration_number(b,'duration_minutes',1,10080);
    ends=starts+make_interval(mins=>minutes);

    IF starts IS NULL OR starts<(p->>'starts_at')::timestamptz OR ends>(p->>'deadline')::timestamptz THEN
        PERFORM fail(400,'task_outside_window','Работа должна помещаться в период плана');
    END IF;

    tags=restoration_strings(b,'required_skills');
    safety=restoration_strings(b,'safety_checklist');
    deps=restoration_strings(b,'dependencies',100);

    IF aid IS NOT NULL THEN
        a=entity(m,'asset',aid);
    END IF;

    IF cid IS NOT NULL THEN
        c=restoration_entity(m,'crews',cid);
    END IF;

    IF vid IS NOT NULL THEN
        v=restoration_entity(m,'vehicles',vid);
    END IF;

    IF (a IS NOT NULL AND a->>'district_id'<>did::text)
      OR (c IS NOT NULL AND c->>'district_id'<>did::text)
      OR (v IS NOT NULL AND v->>'district_id'<>did::text) THEN
        PERFORM fail(400,'district_mismatch');
    END IF;

    INSERT INTO restoration_tasks(id,plan_id,title,instructions,sequence,asset_id,crew_id,vehicle_id,
        required_skills,duration_minutes,planned_start,planned_end,safety_checklist)
    VALUES(rid,plan_id,required_text(b,'title',200),optional_text(b,'instructions',10000),
        restoration_number(b,'sequence',1,10000),aid,cid,vid,tags,minutes,starts,ends,to_jsonb(safety))
    ON CONFLICT(id) DO UPDATE SET title=excluded.title,instructions=excluded.instructions,
        sequence=excluded.sequence,
        asset_id=excluded.asset_id,crew_id=excluded.crew_id,vehicle_id=excluded.vehicle_id,
        required_skills=excluded.required_skills,duration_minutes=excluded.duration_minutes,
        planned_start=excluded.planned_start,planned_end=excluded.planned_end,
            safety_checklist=excluded.safety_checklist,
        version=restoration_tasks.version+1;
    DELETE FROM restoration_dependencies d WHERE d.task_id=rid;
    FOREACH predecessor IN ARRAY deps::uuid[] LOOP
        IF predecessor=rid OR NOT EXISTS(SELECT 1 FROM restoration_tasks t WHERE t.id=predecessor AND
            t.plan_id=$2) THEN
            PERFORM fail(400,'invalid_dependency','Предшественник должен быть другой работой этого плана');
        END IF;

        INSERT INTO restoration_dependencies VALUES(rid,predecessor);
    END LOOP;

    -- UNION, not UNION ALL, bounds traversal even for an adversarial graph.
    IF EXISTS(WITH RECURSIVE ancestors(id) AS (
        SELECT predecessor_id FROM restoration_dependencies WHERE restoration_dependencies.task_id=rid
        UNION SELECT d.predecessor_id FROM restoration_dependencies d JOIN ancestors a ON d.task_id=a.id
    ) SELECT 1 FROM ancestors WHERE id=rid) THEN
        PERFORM fail(409,'dependency_cycle','Зависимости образуют цикл');
    END IF;

    IF jsonb_typeof(b->'requirements') IS DISTINCT FROM 'array' OR jsonb_array_length(b->'requirements')>50
        THEN
        PERFORM fail(400,'invalid_requirements');
    END IF;

    FOR item IN SELECT * FROM jsonb_array_elements(b->'requirements') LOOP
        n=restoration_entity(m,'materials',(item->>'material_id')::uuid);
        w=restoration_entity(m,'warehouses',(item->>'warehouse_id')::uuid);

        IF n->>'district_id'<>did::text OR w->>'district_id'<>did::text THEN
            PERFORM fail(400,
            'district_mismatch');
        END IF;

        IF n->>'active'<>'true' OR w->>'active'<>'true' THEN
            PERFORM fail(409,'resource_inactive');
        END IF;

        INSERT INTO restoration_requirements(task_id,warehouse_id,material_id,quantity,unit_cost,resource_labels)
        VALUES(rid,(w->>'id')::uuid,(n->>'id')::uuid,restoration_number(item,'quantity',0.001,100000000,3),
            (n->>'unit_cost')::numeric,restoration_stock_labels((w->>'id')::uuid,(n->>'id')::uuid))
        ON CONFLICT ON CONSTRAINT restoration_requirements_task_id_warehouse_id_material_id_key
            DO UPDATE SET quantity=EXCLUDED.quantity
        RETURNING id INTO requirement_id;
        IF requirement_id=ANY(kept_requirements) THEN
            RAISE unique_violation USING MESSAGE = 'Duplicate material requirement';
        END IF;
        kept_requirements=array_append(kept_requirements,requirement_id);
    END LOOP;
    DELETE FROM restoration_requirements r WHERE r.task_id=rid AND r.id<>ALL(kept_requirements);

    CALL restoration_touch(plan_id);
    CALL restoration_note(m,plan_id,rid,CASE WHEN old IS NULL THEN 'task_created' ELSE 'task_edited' END,
        required_text(b,'title',200));

    RETURN rid;
END $$;

CREATE OR REPLACE PROCEDURE restoration_task_save(m jsonb, plan_id uuid, task_id uuid, b jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM restoration_write_task(m,plan_id,task_id,b);
    result=restoration_detail(m,plan_id);
END $$;

