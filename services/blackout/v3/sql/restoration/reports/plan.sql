CREATE OR REPLACE FUNCTION restoration_report(m jsonb, plan_id uuid) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    totals jsonb;
    people jsonb;
    costs jsonb;
    durations jsonb;
    decisions jsonb;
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
    WITH assignments AS (
        SELECT t.*,
            CASE WHEN t.status='pending' THEN 'planned' WHEN t.crew_at_start IS NOT NULL THEN 'at_start'
                WHEN t.status='cancelled' THEN 'cancelled' ELSE 'unrecorded' END AS roster_source,
            CASE WHEN t.status='pending' THEN jsonb_build_object('name',c.name,'headcount',c.headcount,
                'leader_id',c.leader_id,'leader_name',u.display_name) ELSE t.crew_at_start END AS roster
        FROM restoration_tasks t JOIN restoration_crews c ON c.id=t.crew_id
            LEFT JOIN users u ON t.status='pending' AND u.id=c.leader_id
        WHERE t.plan_id=$2
    )
    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO people FROM (
        SELECT crew_id AS id,roster->>'name' AS name,roster->'headcount' AS headcount,
            roster->'leader_id' AS leader_id,roster->>'leader_name' AS leader_name,roster_source,
            array_agg(id ORDER BY sequence,id) AS task_ids,count(*) AS tasks,
            count(*) FILTER(WHERE status='completed') AS completed,sum(duration_minutes) AS planned_minutes,
            round(sum(extract(epoch FROM coalesce(finished_at,now())-started_at)/60),1) AS actual_minutes
        FROM assignments GROUP BY crew_id,roster_source,roster ORDER BY name,crew_id,min(sequence)
    ) r;
    WITH amounts AS (
        SELECT n.*,coalesce(n.resource_labels,restoration_stock_labels(n.warehouse_id,n.material_id)) AS labels
        FROM restoration_requirements n JOIN restoration_tasks t ON t.id=n.task_id WHERE t.plan_id=$2
    ), totals_by_material AS (
        SELECT material_id AS id,sum(quantity) AS planned_quantity,sum(consumed) AS consumed_quantity,
            sum(reserved) AS reserved_quantity,sum(quantity*unit_cost) AS planned_cost,
            sum(consumed*unit_cost) AS actual_cost,bool_or(resource_labels IS NULL) AS labels_from_directory
        FROM amounts GROUP BY material_id
    ), names AS (
        SELECT DISTINCT ON (material_id) material_id,labels FROM amounts ORDER BY material_id,id
    )
    SELECT coalesce(jsonb_agg(to_jsonb(r) ORDER BY r.name,r.id),'[]') INTO costs FROM (
        SELECT a.*,n.labels->>'material_name' AS name,n.labels->>'sku' AS sku,n.labels->>'unit' AS unit
        FROM totals_by_material a JOIN names n ON n.material_id=a.id
    ) r;
    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO durations FROM (
        SELECT t.id,t.sequence,t.title,t.status,t.planned_start,t.planned_end,t.started_at,t.finished_at,
            t.accepted_at,
            t.duration_minutes,t.completion_report,t.safety_confirmed,
            round(extract(epoch FROM t.finished_at-t.started_at)/60,1) AS actual_minutes,
            CASE WHEN t.status<>'cancelled' THEN
                greatest(0,round(extract(epoch FROM coalesce(t.finished_at,now())-t.planned_end)/60,1))
            END AS delay_minutes,
            t.reported_by,reporter.display_name AS reported_by_name,u.display_name AS accepted_by_name
        FROM restoration_tasks t LEFT JOIN users u ON u.id=t.accepted_by
            LEFT JOIN users reporter ON reporter.id=t.reported_by WHERE t.plan_id=$2 ORDER BY
            t.sequence,t.id
    ) r;

    decisions=restoration_approval_page(plan_id);
    RETURN jsonb_build_object('plan',p,'generated_at',now(),'totals',totals,'crews',people,'materials',costs,
        'tasks',durations,
        'planned_cost',coalesce((SELECT sum((j->>'planned_cost')::numeric) FROM jsonb_array_elements(costs)
            j),0),
        'actual_cost',coalesce((SELECT sum((j->>'actual_cost')::numeric) FROM jsonb_array_elements(costs) j),
            0),
        'approvals',coalesce((SELECT jsonb_agg(item ORDER BY ordinal DESC)
            FROM jsonb_array_elements(decisions->'approvals') WITH ORDINALITY AS d(item,ordinal)),'[]'),
        'approvals_next_cursor',decisions->'approvals_next_cursor',
        'incident',(SELECT jsonb_build_object('id',i.id,'title',i.title,'description',i.description,
            'status',i.status,'priority',i.priority) FROM incidents i WHERE i.id=(p->>'incident_id')::uuid),
        'closure_report',p->'closure_report');
END $$;

-- Warehouse labels can differ between requirements for the same material.
-- Read the individual historical rows without expanding the whole-plan report.
CREATE OR REPLACE FUNCTION restoration_report_material(m jsonb, plan_id uuid, q jsonb)
RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    size integer=page_size(q,50,100);
    material uuid=(q->>'material_id')::uuid;
    after_id uuid=nullif(q->>'cursor','')::uuid;
    rows jsonb;
BEGIN
    PERFORM restoration_entity(m,'plans',plan_id);
    SELECT coalesce(jsonb_agg(to_jsonb(v) ORDER BY v.id),'[]') INTO rows FROM (
            SELECT n.id,n.warehouse_id,n.material_id,n.quantity,n.consumed,t.sequence,
                coalesce(n.resource_labels,restoration_stock_labels(n.warehouse_id,n.material_id)) AS resource_labels,
                CASE WHEN n.resource_labels IS NULL THEN 'current_directory' ELSE 'requirement' END AS labels_source
            FROM restoration_requirements n JOIN restoration_tasks t ON t.id=n.task_id
            WHERE t.plan_id=$2 AND n.material_id=material AND (after_id IS NULL OR n.id>after_id)
            ORDER BY n.id LIMIT size+1
        ) v;
    IF jsonb_array_length(rows)>size THEN
        RETURN jsonb_build_object('items',rows-size,'next_cursor',rows->(size-1)->>'id');
    END IF;
    RETURN jsonb_build_object('items',rows);
END $$;
