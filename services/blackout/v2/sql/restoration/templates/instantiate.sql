CREATE OR REPLACE PROCEDURE restoration_template_instantiate(m jsonb, template_id uuid, b jsonb, OUT result
    jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    template jsonb;
    plan jsonb;
    item jsonb;
    dep jsonb;
    body jsonb;
    id_map jsonb='{}';
    pid uuid;
    task_id uuid;
    ignored jsonb;
    row_version integer;
    dependencies jsonb;

BEGIN
    PERFORM restoration_planner(m);
    template=restoration_entity(m,'templates',template_id);
    body=b||jsonb_build_object('district_id',template->>'district_id');

    CALL restoration_plan_save(m,NULL,body,plan);
    pid=(plan->>'id')::uuid;

    -- First create all tasks with no edges, then connect the graph. This accepts
    -- templates whose display order differs from topological order.
    FOR item IN SELECT * FROM jsonb_array_elements(template->'tasks') LOOP
        SELECT version INTO row_version FROM restoration_plans WHERE id=pid;
        body=item||jsonb_build_object('version',row_version,'planned_start',
            (b->>'starts_at')::timestamptz+make_interval(secs=>(item->>'offset_minutes')::double
                precision*60),
            'dependencies','[]'::jsonb,'crew_id',NULL,'vehicle_id',NULL,'asset_id',NULL);

        CALL restoration_task_save(m,pid,NULL,body,ignored);
        SELECT id INTO task_id FROM restoration_tasks WHERE plan_id=pid AND
            sequence=(item->>'sequence')::integer;
        id_map=id_map||jsonb_build_object(item->>'key',task_id);
    END LOOP;

    FOR item IN SELECT * FROM jsonb_array_elements(template->'tasks') LOOP
        FOR dep IN SELECT * FROM jsonb_array_elements(item->'dependencies') LOOP
            INSERT INTO restoration_dependencies(task_id,predecessor_id)
              VALUES((id_map->>(item->>'key'))::uuid,(id_map->>(dep#>>'{}'))::uuid);
        END LOOP;
    END LOOP;

    CALL restoration_note(m,pid,NULL,'template_applied','Создано по шаблону «'||(template->>'name')||'»',
        jsonb_build_object('template_id',template_id));

    result=restoration_detail(m,pid);
END $$;

