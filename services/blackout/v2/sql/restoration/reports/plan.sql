CREATE OR REPLACE FUNCTION restoration_report(m jsonb, plan_id uuid) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    totals jsonb;
    people jsonb;
    costs jsonb;
    durations jsonb;
    completed integer;
    total integer;

BEGIN
    p=restoration_entity(m,'plans',plan_id);
    SELECT count(*),count(*) FILTER(WHERE status='completed') INTO total,completed
      FROM restoration_tasks t WHERE t.plan_id=$2;
    SELECT jsonb_build_object('total_tasks',total,'completed_tasks',completed,
        'progress',CASE WHEN total=0 THEN 0 ELSE round(sum(t.progress)::numeric/total,1) END,
        'planned_minutes',coalesce(sum(t.duration_minutes),0),
        'actual_minutes',coalesce(round(sum(extract(epoch FROM coalesce(t.finished_at,
            now())-t.started_at)/60),1),0),
        'blocked_tasks',count(*) FILTER(WHERE t.status='blocked'),
        'review_tasks',count(*) FILTER(WHERE t.status='review'),
        'late_tasks',count(*) FILTER(WHERE coalesce(t.finished_at,now())>t.planned_end AND
            t.status<>'cancelled')
    ) INTO totals FROM restoration_tasks t WHERE t.plan_id=$2;
    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO people FROM (
        SELECT c.id,c.name,c.headcount,u.display_name AS leader_name,count(*) AS tasks,
            count(*) FILTER(WHERE t.status='completed') AS completed,
            sum(t.duration_minutes) AS planned_minutes,
            round(sum(extract(epoch FROM coalesce(t.finished_at,now())-t.started_at)/60),1) AS actual_minutes
        FROM restoration_tasks t JOIN restoration_crews c ON c.id=t.crew_id JOIN users u ON u.id=c.leader_id
        WHERE t.plan_id=$2 GROUP BY c.id,u.display_name ORDER BY c.name,c.id
    ) r;
    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO costs FROM (
        SELECT mat.id,mat.sku,mat.name,mat.unit,sum(n.quantity) AS planned_quantity,
            sum(n.consumed) AS consumed_quantity,sum(n.reserved) AS reserved_quantity,
            sum(n.quantity*n.unit_cost) AS planned_cost,sum(n.consumed*n.unit_cost) AS actual_cost
        FROM restoration_requirements n JOIN restoration_tasks t ON t.id=n.task_id
          JOIN restoration_materials mat ON mat.id=n.material_id
        WHERE t.plan_id=$2 GROUP BY mat.id ORDER BY mat.name,mat.id
    ) r;
    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO durations FROM (
        SELECT t.id,t.sequence,t.title,t.status,t.planned_start,t.planned_end,t.started_at,t.finished_at,
            t.accepted_at,
            t.duration_minutes,t.completion_report,t.safety_confirmed,
            round(extract(epoch FROM t.finished_at-t.started_at)/60,1) AS actual_minutes,
            greatest(0,round(extract(epoch FROM coalesce(t.finished_at,now())-t.planned_end)/60,1))
                AS delay_minutes,
            u.display_name AS accepted_by_name
        FROM restoration_tasks t LEFT JOIN users u ON u.id=t.accepted_by WHERE t.plan_id=$2 ORDER BY
            t.sequence,t.id
    ) r;

    RETURN jsonb_build_object('plan',p,'generated_at',now(),'totals',totals,'crews',people,'materials',costs,
        'tasks',durations,
        'planned_cost',coalesce((SELECT sum((j->>'planned_cost')::numeric) FROM jsonb_array_elements(costs)
            j),0),
        'actual_cost',coalesce((SELECT sum((j->>'actual_cost')::numeric) FROM jsonb_array_elements(costs) j),
            0),
        'approvals',coalesce((SELECT jsonb_agg(a ORDER BY a.created_at,a.id)
            FROM (SELECT ap.id,ap.plan_id,ap.revision,ap.actor_id,ap.decision,ap.comment,ap.created_at
                  FROM restoration_approvals ap WHERE ap.plan_id=$2) a),'[]'),
        'closure_report',p->'closure_report');
END $$;

