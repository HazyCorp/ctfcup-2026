CREATE OR REPLACE PROCEDURE restoration_task_delete(m jsonb, plan_id uuid, task_id uuid, b jsonb, OUT result
    jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
BEGIN
    PERFORM restoration_editable(m,plan_id,b);
    PERFORM restoration_task(m,plan_id,task_id);

    IF EXISTS(SELECT 1 FROM restoration_ledger l WHERE l.task_id=$3) THEN
        PERFORM fail(409,'task_has_history','Работу со складской историей нельзя удалить');
    END IF;

    IF EXISTS(SELECT 1 FROM restoration_dependencies d WHERE d.predecessor_id=task_id) THEN
        PERFORM fail(409,'task_has_dependents','Сначала уберите зависимости от этой работы');
    END IF;

    DELETE FROM restoration_tasks t WHERE t.id=task_id AND t.plan_id=$2;
    CALL restoration_touch(plan_id);
    CALL restoration_note(m,plan_id,NULL,'task_deleted','Удалена работа',jsonb_build_object('deleted_task_id',
        task_id));

    result=restoration_detail(m,plan_id);
END $$;

