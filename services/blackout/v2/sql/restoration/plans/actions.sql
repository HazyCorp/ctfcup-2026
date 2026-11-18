CREATE OR REPLACE PROCEDURE restoration_plan_action(m jsonb, plan_id uuid, b jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;
    analysis jsonb;
    decision text;
    snapshot jsonb;
    action text=required_text(b,'action',40);
    comment text=optional_text(b,
    'comment',10000);
    uid uuid=(m->>'user_id')::uuid;
    approval_id uuid;
    operation_id uuid=(b->>'command_id')::uuid;
    r record;

BEGIN
    PERFORM restoration_planner(m);
    p=restoration_entity(m,'plans',plan_id,true);
    PERFORM version(p,b);

    IF action='submit' THEN
        IF p->>'status'<>'draft' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        analysis=restoration_analysis(m,plan_id);

        IF analysis->>'ready'<>'true' THEN
            PERFORM fail(409,'plan_not_ready','Устраните замечания проверки готовности');
        END IF;

        UPDATE restoration_plans SET status='submitted',submitted_by=uid,submitted_at=now() WHERE id=plan_id;
        decision='submitted';

    ELSIF action='approve' THEN
        PERFORM require_role(m,'senior_dispatcher');

        IF p->>'status'<>'submitted' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        IF uid IN ((p->>'author_id')::uuid,(p->>'submitted_by')::uuid) THEN
            PERFORM fail(403,'independent_approval','План согласует другой старший диспетчер');
        END IF;

        analysis=restoration_analysis(m,plan_id);

        IF analysis->>'ready'<>'true' THEN
            PERFORM fail(409,'plan_not_ready',
            'Ресурсы изменились: повторите проверку готовности');
        END IF;

        FOR r IN SELECT n.* FROM restoration_requirements n JOIN restoration_tasks t ON t.id=n.task_id
          WHERE t.plan_id=$2 ORDER BY n.warehouse_id,n.material_id,n.id LOOP
            CALL restoration_stock_delta(m,r.warehouse_id,r.material_id,plan_id,r.task_id,'reserve',
                r.quantity,0,r.quantity,'Согласование плана',operation_id);

            UPDATE restoration_requirements SET reserved=r.quantity,
                resource_labels=restoration_stock_labels(r.warehouse_id,r.material_id) WHERE id=r.id;
        END LOOP;

        UPDATE restoration_plans SET status='approved',approver_id=uid,approved_at=now(),
            approved_revision=revision WHERE id=plan_id;
        decision='approved';

    ELSIF action='reject' THEN
        PERFORM require_role(m,'senior_dispatcher');

        IF p->>'status'<>'submitted' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        comment=required_text(b,'comment',10000);
        UPDATE restoration_plans SET status='draft',submitted_by=NULL,submitted_at=NULL WHERE id=plan_id;
        decision='rejected';

    ELSIF action='reopen' THEN
        IF p->>'status' NOT IN ('submitted','approved') THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        comment=required_text(b,'comment',10000);
        CALL restoration_release(m,plan_id,operation_id);

        UPDATE restoration_plans SET status='draft',approved_revision=NULL,approver_id=NULL,approved_at=NULL,
            submitted_by=NULL,submitted_at=NULL WHERE id=plan_id;
        decision='reopened';

    ELSIF action='start' THEN
        IF p->>'status'<>'approved' OR p->'revision' IS DISTINCT FROM p->'approved_revision' THEN
            PERFORM
            fail(409,'invalid_state');
        END IF;

        IF now()<(p->>'starts_at')::timestamptz THEN
            PERFORM fail(409,'too_early',
            'Период работ ещё не начался');
        END IF;

        analysis=restoration_analysis(m,plan_id);

        IF analysis->>'ready'<>'true' THEN
            PERFORM fail(409,'plan_not_ready');
        END IF;

        UPDATE restoration_plans SET status='active',started_at=now() WHERE id=plan_id;

    ELSIF action='complete' THEN
        IF p->>'status'<>'active' THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        IF NOT EXISTS(SELECT 1 FROM restoration_tasks t WHERE t.plan_id=$2)
          OR EXISTS(SELECT 1 FROM restoration_tasks t WHERE t.plan_id=$2 AND t.status<>'completed') THEN
            PERFORM fail(409,'unfinished_tasks','Сначала примите результаты всех работ');
        END IF;

        comment=required_text(b,'comment',10000);
        CALL restoration_release(m,plan_id,operation_id);

        UPDATE restoration_plans SET status='completed',completed_at=now(),closure_report=comment WHERE
            id=plan_id;

        -- Resolving the linked incident remains an explicit dispatcher operation;
        -- several plans can contribute to the same incident.
    ELSIF action='cancel' THEN
        IF p->>'status' IN ('completed','cancelled') THEN
            PERFORM fail(409,'invalid_state');
        END IF;

        IF EXISTS(SELECT 1 FROM restoration_tasks t WHERE t.plan_id=$2 AND t.status IN ('running','blocked',
            'review')) THEN
            PERFORM fail(409,'work_in_progress','Завершите и примите начатые работы перед отменой плана');
        END IF;

        comment=required_text(b,'comment',10000);
        CALL restoration_release(m,plan_id,operation_id);

        UPDATE restoration_tasks SET status='cancelled',version=version+1 WHERE restoration_tasks.plan_id=$2
            AND status='pending';
        UPDATE restoration_plans SET status='cancelled',completed_at=now(),closure_report=comment WHERE
            id=plan_id;

    ELSE
        PERFORM fail(400,'invalid_action');
    END IF;

    IF decision IS NOT NULL THEN
        -- Capture the decision before the version bump. Its tasks also belong
        -- to the response since the remaining writes only touch plan metadata.
        snapshot=restoration_snapshot(plan_id);
        INSERT INTO restoration_approvals(plan_id,revision,actor_id,decision,comment,snapshot)
          VALUES(plan_id,(p->>'revision')::integer,uid,decision,comment,snapshot) RETURNING id INTO approval_id;
        INSERT INTO restoration_approval_stock(approval_id,task_id,labels)
            SELECT approval_id,n.task_id,jsonb_object_agg(n.id,jsonb_build_object(
                'resource_labels',restoration_stock_labels(n.warehouse_id,n.material_id),'labels_source','decision'))
            FROM restoration_requirements n JOIN restoration_tasks t ON t.id=n.task_id
            WHERE t.plan_id=$2 GROUP BY n.task_id;
    END IF;

    CALL restoration_touch(plan_id,false);
    CALL restoration_note(m,plan_id,NULL,'plan_'||action,comment,
        jsonb_build_object('previous_status',p->>'status','revision',p->'revision'));

    result=restoration_detail(m,plan_id,snapshot->'tasks');
END $$;

