CREATE OR REPLACE PROCEDURE restoration_comment(m jsonb, plan_id uuid, b jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    task_id uuid=nullif(b->>'task_id','')::uuid;
    p jsonb;

BEGIN
    p=restoration_entity(m,'plans',plan_id);
    PERFORM require_role(m,'engineer','dispatcher','senior_dispatcher','crew_lead');

    IF task_id IS NOT NULL THEN
        PERFORM restoration_task(m,plan_id,task_id);
    END IF;

    IF NOT (m->'roles' ?| ARRAY['engineer','dispatcher','senior_dispatcher'])
       AND NOT EXISTS(SELECT 1 FROM restoration_tasks t JOIN restoration_crews c ON
        c.id=t.crew_id
        WHERE t.plan_id=$2 AND c.leader_id=(m->>'user_id')::uuid AND (task_id IS NULL OR t.id=task_id)) THEN
        PERFORM fail(403,'forbidden');
    END IF;

    IF p->>'status' IN ('completed','cancelled') THEN
        PERFORM fail(409,'plan_closed');
    END IF;

    CALL restoration_note(m,plan_id,task_id,'comment',required_text(b,'message',4000));

    result=restoration_detail(m,plan_id);
END $$;
