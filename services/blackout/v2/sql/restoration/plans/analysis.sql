CREATE OR REPLACE FUNCTION restoration_analysis(m jsonb, plan_id uuid)
RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    t record;
    d record;
    x record;
    issue jsonb;
    issues jsonb='[]';
    schedule jsonb='{}';
    latest jsonb='{}';
    rows jsonb='[]';
    needed jsonb='[]';
    earliest timestamptz;
    finish timestamptz;
    latest_start timestamptz;
    latest_end timestamptz;
    project_finish timestamptz;
    total integer;
    visited integer=0;
    advanced boolean;
    done_ids uuid[]='{}';
    reverse_ids uuid[]='{}';
    cost numeric=0;
    used_cost numeric=0;
    shortage numeric;
    minutes numeric;
    task_id uuid;

BEGIN
    p=restoration_entity(m,'plans',plan_id);
    SELECT count(*) INTO total FROM restoration_tasks r WHERE r.plan_id=$2;

    IF total=0 THEN
        issues=issues||jsonb_build_array(jsonb_build_object('code','empty_plan','message',
        'Добавьте хотя бы одну работу'));
    END IF;

    -- Kahn traversal computes constrained earliest finishes without enumerating
    -- paths. At most 100 tasks are admitted by the mutation procedure.
    WHILE visited<total LOOP
        advanced=false;

        FOR t IN SELECT * FROM restoration_tasks r WHERE r.plan_id=$2 AND NOT r.id=ANY(done_ids) ORDER BY
            sequence,id LOOP
            IF EXISTS(SELECT 1 FROM restoration_dependencies dep WHERE dep.task_id=t.id AND
                NOT dep.predecessor_id=ANY(done_ids)) THEN
                CONTINUE;
            END IF;

            earliest=greatest((p->>'starts_at')::timestamptz,t.planned_start);

            FOR d IN SELECT predecessor_id FROM restoration_dependencies WHERE
                restoration_dependencies.task_id=t.id LOOP
                earliest=greatest(earliest,(schedule->d.predecessor_id::text->>'finish')::timestamptz);
            END LOOP;

            finish=earliest+make_interval(mins=>t.duration_minutes);
            project_finish=greatest(project_finish,finish);
            schedule=schedule||jsonb_build_object(t.id::text,jsonb_build_object('start',earliest,'finish',
                finish));
            done_ids=array_append(done_ids,t.id);
            reverse_ids=array_prepend(t.id,reverse_ids);
            visited=visited+1;
            advanced=true;
        END LOOP;

        IF NOT advanced THEN
            PERFORM fail(409,'dependency_cycle');
        END IF;
    END LOOP;

    FOREACH task_id IN ARRAY reverse_ids LOOP
        SELECT * INTO t FROM restoration_tasks r WHERE r.id=task_id;
        latest_end=(p->>'deadline')::timestamptz;

        FOR d IN SELECT dep.task_id AS child FROM restoration_dependencies dep WHERE
            dep.predecessor_id=task_id LOOP
            latest_end=least(latest_end,(latest->>d.child::text)::timestamptz);
        END LOOP;

        latest_start=latest_end-make_interval(mins=>t.duration_minutes);
        latest=latest||jsonb_build_object(task_id::text,latest_start);
    END LOOP;

    FOR t IN SELECT r.*,c.name AS crew_name,c.status AS crew_status,c.available_from,c.available_until,
        c.skills,
          v.name AS vehicle_name,v.status AS vehicle_status,v.inspection_due
        FROM restoration_tasks r LEFT JOIN restoration_crews c ON c.id=r.crew_id
          LEFT JOIN restoration_vehicles v ON v.id=r.vehicle_id WHERE r.plan_id=$2 ORDER BY r.sequence,r.id
              LOOP
        issue='[]';

        IF t.crew_id IS NULL THEN
            issue=issue||jsonb_build_array(jsonb_build_object('code','crew_missing',
            'message','Не назначена бригада'));

        ELSE
            IF t.crew_status<>'ready' THEN
                issue=issue||jsonb_build_array(jsonb_build_object('code',
                'crew_unavailable','message','Бригада недоступна'));
            END IF;

            IF NOT t.required_skills<@t.skills THEN
                issue=issue||jsonb_build_array(jsonb_build_object('code',
                'skills_missing','message','У бригады нет нужных допусков'));
            END IF;

            IF t.available_from>t.planned_start OR t.available_until<t.planned_end THEN
                issue=issue||jsonb_build_array(jsonb_build_object('code','crew_window','message',
                    'Работа вне периода доступности бригады'));
            END IF;

            IF NOT EXISTS(SELECT 1 FROM restoration_crews c JOIN memberships ms ON ms.user_id=c.leader_id AND
                ms.organization_id=c.organization_id
                JOIN users u ON u.id=ms.user_id JOIN membership_roles mr ON mr.user_id=ms.user_id AND
                    mr.organization_id=ms.organization_id AND mr.role='crew_lead'
                WHERE c.id=t.crew_id AND ms.enabled AND u.enabled AND (ms.all_districts OR EXISTS(
                    SELECT 1 FROM membership_districts md WHERE md.user_id=ms.user_id AND
                        md.organization_id=ms.organization_id AND md.district_id=c.district_id))) THEN
                issue=issue||jsonb_build_array(jsonb_build_object('code','crew_leader_inactive','message',
                    'Руководитель бригады потерял доступ к району'));
            END IF;
        END IF;

        IF t.vehicle_id IS NOT NULL AND (t.vehicle_status<>'ready' OR t.inspection_due<t.planned_end::date)
            THEN
            issue=issue||jsonb_build_array(jsonb_build_object('code','vehicle_unavailable','message',
                'Техника недоступна или истекает техосмотр'));
        END IF;

        IF EXISTS(SELECT 1 FROM restoration_dependencies dep JOIN restoration_tasks pred ON
            pred.id=dep.predecessor_id
            WHERE dep.task_id=t.id AND pred.planned_end>t.planned_start) THEN
            issue=issue||jsonb_build_array(jsonb_build_object('code','dependency_schedule','message',
                'Работа начинается раньше окончания предшественника'));
        END IF;

        FOR x IN SELECT other.id,other.title,p2.id AS other_plan,p2.title AS other_plan_title,
            CASE WHEN other.crew_id=t.crew_id THEN 'crew_conflict' ELSE 'vehicle_conflict' END AS code
            FROM restoration_tasks other JOIN restoration_plans p2 ON p2.id=other.plan_id
            WHERE other.id<>t.id AND p2.organization_id=(m->>'organization_id')::uuid
              AND (p2.id=plan_id OR p2.status IN ('approved','active'))
              AND other.status NOT IN ('completed','cancelled')
              AND ((t.crew_id IS NOT NULL AND other.crew_id=t.crew_id) OR (t.vehicle_id IS NOT NULL AND
                  other.vehicle_id=t.vehicle_id))
              AND other.planned_start<t.planned_end AND other.planned_end>t.planned_start LOOP
            issue=issue||jsonb_build_array(jsonb_build_object('code',x.code,'message',
                'Пересечение с работой «'||x.title||'»',
                'conflict_task_id',x.id,'conflict_plan_id',x.other_plan));
        END LOOP;

        earliest=(schedule->t.id::text->>'start')::timestamptz;
        finish=(schedule->t.id::text->>'finish')::timestamptz;
        minutes=extract(epoch FROM (latest->>t.id::text)::timestamptz-earliest)/60;
        rows=rows||jsonb_build_array(jsonb_build_object('id',t.id,'sequence',t.sequence,'title',t.title,
            'crew_name',t.crew_name,'vehicle_name',t.vehicle_name,'earliest_start',earliest,'earliest_finish',
                finish,
            'latest_start',latest->t.id::text,'slack_minutes',round(minutes,1),'critical',minutes<=0,
            'blocked_by',coalesce((SELECT jsonb_agg(pred.id ORDER BY pred.sequence) FROM
                restoration_dependencies dep
                JOIN restoration_tasks pred ON pred.id=dep.predecessor_id WHERE dep.task_id=t.id AND
                    pred.status<>'completed'),'[]'),
            'overdue',t.status NOT IN ('completed','cancelled') AND t.planned_end<now(),'issues',issue));

        FOR x IN SELECT value FROM jsonb_array_elements(issue) LOOP
            issues=issues||jsonb_build_array(x.value||jsonb_build_object('task_id',t.id,'task_title',
                t.title));
        END LOOP;
    END LOOP;

    FOR x IN SELECT n.warehouse_id,n.material_id,w.name AS warehouse_name,mat.name AS material_name,mat.unit,
          w.active AS warehouse_active,mat.active AS material_active,sum(n.quantity-n.consumed) AS required,
          sum(n.reserved) AS own_reserved,coalesce(s.on_hand-s.reserved,0) AS available,
          sum(n.quantity*n.unit_cost) AS planned_cost,sum(n.consumed*n.unit_cost) AS consumed_cost
        FROM restoration_requirements n JOIN restoration_tasks plan_task ON plan_task.id=n.task_id
          JOIN restoration_warehouses w ON w.id=n.warehouse_id JOIN restoration_materials mat ON
              mat.id=n.material_id
          LEFT JOIN restoration_stock s ON s.warehouse_id=n.warehouse_id AND s.material_id=n.material_id
        WHERE plan_task.plan_id=$2 GROUP BY n.warehouse_id,n.material_id,w.name,mat.name,mat.unit,w.active,
            mat.active,s.on_hand,s.reserved LOOP
        shortage=greatest(0,x.required-x.available-x.own_reserved);
        cost=cost+x.planned_cost;
        used_cost=used_cost+x.consumed_cost;
        needed=needed||jsonb_build_array(to_jsonb(x)||jsonb_build_object('shortage',shortage));

        IF shortage>0 THEN
            issues=issues||jsonb_build_array(jsonb_build_object('code','stock_shortage',
            'message','Не хватает материала «'||x.material_name||'» на складе «'||x.warehouse_name||'»',
            'warehouse_id',x.warehouse_id,'material_id',x.material_id,'shortage',shortage));
        END IF;

        IF NOT x.warehouse_active OR NOT x.material_active THEN
            issues=issues||jsonb_build_array(jsonb_build_object('code','resource_inactive','message',
                'Склад или материал отключён'));
        END IF;
    END LOOP;

    IF cost>(p->>'budget')::numeric THEN
        issues=issues||jsonb_build_array(jsonb_build_object('code',
        'budget_exceeded','message','Стоимость материалов превышает бюджет'));
    END IF;

    IF project_finish>(p->>'deadline')::timestamptz THEN
        issues=issues||jsonb_build_array(jsonb_build_object('code','deadline_exceeded','message',
        'Цепочка работ не укладывается в срок'));
    END IF;

    RETURN jsonb_build_object('plan_id',plan_id,'revision',p->'revision','version',p->'version',
        'ready',jsonb_array_length(issues)=0,'issues',issues,'tasks',rows,'materials',needed,
        'estimated_finish',project_finish,'planned_cost',cost,'consumed_cost',used_cost,
        'budget',p->'budget','budget_remaining',(p->>'budget')::numeric-cost);
END $$;
