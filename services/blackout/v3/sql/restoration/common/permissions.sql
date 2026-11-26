CREATE OR REPLACE FUNCTION restoration_planner(m jsonb) RETURNS void LANGUAGE plpgsql AS $$
#variable_conflict use_variable
BEGIN
    PERFORM require_role(m,'engineer','dispatcher','senior_dispatcher');
END $$;

CREATE OR REPLACE FUNCTION restoration_editable(m jsonb, plan_id uuid, b jsonb)
RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    p jsonb;

BEGIN
    PERFORM restoration_planner(m);
    p=restoration_entity(m,'plans',plan_id,true);
    PERFORM version(p,b);

    IF p->>'status'<>'draft' THEN
        PERFORM fail(409,'plan_not_draft','Изменять состав работ можно только в черновике');
    END IF;

    RETURN p;
END $$;

