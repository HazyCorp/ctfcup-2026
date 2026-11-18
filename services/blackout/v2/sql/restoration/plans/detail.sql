CREATE OR REPLACE FUNCTION restoration_tasks_snapshot(plan_id uuid) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN (SELECT coalesce(jsonb_agg(task ORDER BY task.sequence,task.id),'[]') FROM (
        SELECT t.*,
            ARRAY(SELECT d.predecessor_id FROM restoration_dependencies d
                WHERE d.task_id=t.id ORDER BY d.predecessor_id) AS dependencies,
            ARRAY(SELECT to_jsonb(r)-'resource_labels' FROM restoration_requirements r
                WHERE r.task_id=t.id ORDER BY r.id) AS requirements
        FROM restoration_tasks t WHERE t.plan_id=$1
    ) task);
END $$;

CREATE OR REPLACE FUNCTION restoration_snapshot(plan_id uuid) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN (SELECT to_jsonb(p)||jsonb_build_object('tasks',restoration_tasks_snapshot($1))
        FROM restoration_plans p WHERE p.id=$1);
END $$;

-- The cursor is an immutable approval ID from this plan; earlier pages keep
-- their position when a later decision is inserted with the same timestamp.
CREATE OR REPLACE FUNCTION restoration_approval_page(plan uuid, cursor_id uuid DEFAULT NULL) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE
    cursor_time timestamptz;
    page jsonb;
BEGIN
    IF cursor_id IS NOT NULL THEN
        SELECT created_at INTO cursor_time FROM restoration_approvals WHERE plan_id=plan AND id=cursor_id;
        IF NOT FOUND THEN
            PERFORM fail(400,'invalid_cursor','Некорректная страница решений.');
        END IF;
    END IF;
    WITH candidates AS MATERIALIZED (
        SELECT id,plan_id,revision,actor_id,decision,comment,created_at FROM restoration_approvals
        WHERE plan_id=plan AND (cursor_id IS NULL OR (created_at,id)<(cursor_time,cursor_id))
        ORDER BY created_at DESC,id DESC LIMIT 33
    ), visible AS (SELECT * FROM candidates ORDER BY created_at DESC,id DESC LIMIT 32)
    SELECT jsonb_build_object('approvals',coalesce(jsonb_agg(to_jsonb(v) ORDER BY v.created_at DESC,v.id DESC),'[]'),
        'approvals_next_cursor',CASE WHEN (SELECT count(*) FROM candidates)>32
            THEN (SELECT id FROM visible ORDER BY created_at,id LIMIT 1) END)
    INTO page FROM visible v;
    RETURN page;
END $$;

CREATE OR REPLACE FUNCTION restoration_update_page(plan uuid, q jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    size integer=page_size(q,200,200);
    entries refcursor;
    pos record;
    page jsonb;
BEGIN
    SELECT * INTO pos FROM page_position(q->>'cursor');
    OPEN entries FOR
        SELECT to_jsonb(r)||jsonb_build_object('actor_name',u.display_name)
        FROM restoration_updates r LEFT JOIN users u ON u.id=r.actor_id
        WHERE r.plan_id=plan AND (pos.after_time IS NULL OR r.created_at<pos.after_time OR
                                  (r.created_at=pos.after_time AND r.id>pos.after_id))
        ORDER BY r.created_at DESC,r.id LIMIT size+1;
    page=archive_page(entries,size);
    RETURN jsonb_build_object('updates',page->'items') ||
        CASE WHEN page ? 'next_cursor' THEN jsonb_build_object('updates_next_cursor',page->'next_cursor')
             ELSE '{}'::jsonb END;
END $$;

CREATE OR REPLACE FUNCTION restoration_detail(m jsonb, plan_id uuid, tasks jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    approvals jsonb;

BEGIN
    p=restoration_entity(m,'plans',plan_id);
    approvals=restoration_approval_page(plan_id);

    -- Reuse the row already read and authorized above. Keep history in its own
    -- statement so compact writes never plan or execute the history join.
    p=p||approvals||jsonb_build_object('tasks',coalesce(tasks,restoration_tasks_snapshot(plan_id)));
    IF m->>'_response_view'='compact' THEN
        RETURN p;
    END IF;

    RETURN p||restoration_update_page(plan_id,'{}');
END $$;

CREATE OR REPLACE FUNCTION restoration_detail(m jsonb, plan_id uuid) RETURNS jsonb LANGUAGE sql AS $$
    SELECT restoration_detail(m,plan_id,NULL::jsonb)
$$;
