CREATE OR REPLACE PROCEDURE restoration_template_save(m jsonb, b jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    content jsonb;
    pid uuid=(b->>'plan_id')::uuid;
    template_id uuid;

BEGIN
    PERFORM restoration_planner(m);
    p=restoration_entity(m,'plans',pid);

    IF (SELECT count(*) FROM restoration_templates WHERE organization_id=(m->>'organization_id')::uuid)>=200
        THEN
        PERFORM fail(409,'template_limit');
    END IF;

    SELECT coalesce(jsonb_agg(jsonb_build_object(
        'key',t.id,'title',t.title,'instructions',t.instructions,'sequence',t.sequence,
        'duration_minutes',t.duration_minutes,'required_skills',t.required_skills,'safety_checklist',
            t.safety_checklist,
        'offset_minutes',extract(epoch FROM t.planned_start-(p->>'starts_at')::timestamptz)/60,
        'dependencies',coalesce((SELECT jsonb_agg(d.predecessor_id) FROM restoration_dependencies d WHERE
            d.task_id=t.id),'[]'),
        'requirements',coalesce((SELECT jsonb_agg(jsonb_build_object('warehouse_id',n.warehouse_id,
            'material_id',n.material_id,'quantity',n.quantity)) FROM restoration_requirements n WHERE
                n.task_id=t.id),'[]')
    ) ORDER BY t.sequence,t.id),'[]') INTO content FROM restoration_tasks t WHERE t.plan_id=pid;

    IF jsonb_array_length(content)=0 THEN
        PERFORM fail(409,'empty_plan');
    END IF;

    INSERT INTO restoration_templates(organization_id,district_id,name,description,tasks,author_id)
    VALUES((m->>'organization_id')::uuid,(p->>'district_id')::uuid,required_text(b,'name',160),
        optional_text(b,'description',4000),content,(m->>'user_id')::uuid)
    RETURNING id,to_jsonb(restoration_templates) INTO template_id,result;

    CALL audit_event(m,(p->>'district_id')::uuid,'restoration_template',template_id,'created');
END $$;

