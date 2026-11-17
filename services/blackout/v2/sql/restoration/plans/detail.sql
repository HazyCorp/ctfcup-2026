CREATE OR REPLACE FUNCTION restoration_tasks_snapshot(plan_id uuid) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN coalesce((SELECT jsonb_agg(to_jsonb(t)||jsonb_build_object(
            'dependencies',coalesce((SELECT jsonb_agg(predecessor_id ORDER BY predecessor_id)
                FROM restoration_dependencies d WHERE d.task_id=t.id),'[]'),
            'requirements',coalesce((SELECT jsonb_agg(to_jsonb(r) ORDER BY r.id)
                FROM restoration_requirements r WHERE r.task_id=t.id),'[]')
        ) ORDER BY t.sequence,t.id) FROM restoration_tasks t WHERE t.plan_id=$1),'[]');
END $$;

CREATE OR REPLACE FUNCTION restoration_snapshot(plan_id uuid) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN (SELECT to_jsonb(p)||jsonb_build_object('tasks',restoration_tasks_snapshot($1))
        FROM restoration_plans p WHERE p.id=$1);
END $$;

CREATE OR REPLACE FUNCTION restoration_detail(m jsonb, plan_id uuid) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    approvals jsonb;
    updates jsonb;

BEGIN
    p=restoration_entity(m,'plans',plan_id);
    SELECT coalesce(jsonb_agg(to_jsonb(a) ORDER BY a.created_at DESC,a.id),'[]') INTO approvals
            FROM (SELECT id,plan_id,revision,actor_id,decision,comment,created_at
                FROM restoration_approvals WHERE restoration_approvals.plan_id=$2) a;

    -- Reuse the row already read and authorized above. Keep history in its own
    -- statement so compact writes never plan or execute the history join.
    p=p||jsonb_build_object('tasks',restoration_tasks_snapshot(plan_id),'approvals',approvals);
    IF m->>'_response_view'='compact' THEN
        RETURN p;
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(u) ORDER BY u.created_at DESC,u.id),'[]') INTO updates
            FROM (SELECT r.*,users.display_name AS actor_name FROM restoration_updates r JOIN users ON
                users.id=r.actor_id
                  WHERE r.plan_id=$2 ORDER BY r.created_at DESC,r.id LIMIT 200) u;
    RETURN p||jsonb_build_object('updates',updates);
END $$;

