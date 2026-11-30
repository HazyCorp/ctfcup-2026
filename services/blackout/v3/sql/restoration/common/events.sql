CREATE OR REPLACE PROCEDURE restoration_note(m jsonb, plan_id uuid, task_id uuid, kind text, message text,
    details jsonb DEFAULT '{}')
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    did uuid;

BEGIN
    SELECT district_id INTO did FROM restoration_plans WHERE id=plan_id;

    INSERT INTO restoration_updates(plan_id,task_id,actor_id,kind,message,details)
      VALUES(plan_id,task_id,(m->>'user_id')::uuid,kind,message,details);

    CALL audit_event(m,did,'restoration',plan_id,kind,details||jsonb_build_object('task_id',task_id));
END $$;

CREATE OR REPLACE PROCEDURE restoration_touch(plan_id uuid, revise boolean DEFAULT true) LANGUAGE plpgsql
    AS $$
#variable_conflict use_variable
BEGIN
    UPDATE restoration_plans SET version=version+1,revision=revision+CASE WHEN revise THEN 1 ELSE 0 END,
        updated_at=now() WHERE id=plan_id;
END $$;

