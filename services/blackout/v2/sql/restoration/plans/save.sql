CREATE OR REPLACE PROCEDURE restoration_plan_save(m jsonb, entity_id uuid, b jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    old jsonb;
    did uuid;
    rid uuid=coalesce(entity_id,portal.uuid7());
    incident jsonb;
    incident_id uuid=nullif(b->>'incident_id','')::uuid;
    coordinator uuid;
    starts timestamptz=(b->>'starts_at')::timestamptz;
    ends timestamptz=(b->>'deadline')::timestamptz;

BEGIN
    PERFORM restoration_planner(m);

    IF entity_id IS NOT NULL THEN
        old=restoration_editable(m,entity_id,b);
        did=(old->>'district_id')::uuid;

        IF b ? 'district_id' AND b->>'district_id'<>did::text THEN
            PERFORM fail(400,'district_immutable');
        END IF;

    ELSE
        did=district(m,(b->>'district_id')::uuid);

        -- The incident that motivated the plan is chosen when the plan is
        -- created. It must sit in the same district as the draft itself.
        IF incident_id IS NOT NULL THEN
            incident=entity(m,'incident',incident_id);

            IF incident->>'district_id'<>did::text THEN
                PERFORM fail(400,'district_mismatch');
            END IF;
        END IF;
    END IF;

    IF starts IS NULL OR ends IS NULL OR ends<=starts OR ends-starts>interval '90 days' THEN
        PERFORM fail(400,'invalid_schedule','Период плана должен составлять от минуты до 90 дней');
    END IF;

    IF EXISTS(SELECT 1 FROM restoration_tasks t WHERE t.plan_id=rid AND (t.planned_start<starts OR
        t.planned_end>ends)) THEN
        PERFORM fail(409,'tasks_outside_window','Сначала перенесите работы в новый период');
    END IF;

    coordinator=person(m,did,(b->>'coordinator_id')::uuid);
    PERFORM require_role(member(coordinator,(m->>'organization_id')::uuid),'engineer','dispatcher',
        'senior_dispatcher');

    INSERT INTO restoration_plans(id,organization_id,district_id,title,objective,incident_id,priority,
        coordinator_id,author_id,starts_at,deadline,budget)
    VALUES(rid,(m->>'organization_id')::uuid,did,required_text(b,'title',200),optional_text(b,'objective',
        10000),
        incident_id,coalesce(b->>'priority','normal'),coordinator,(m->>'user_id')::uuid,starts,ends,
        restoration_number(b,'budget',0,1000000000,2))
    ON CONFLICT(id) DO UPDATE SET title=excluded.title,objective=excluded.objective,
        incident_id=excluded.incident_id,
        priority=excluded.priority,coordinator_id=excluded.coordinator_id,starts_at=excluded.starts_at,
        deadline=excluded.deadline,budget=excluded.budget,version=restoration_plans.version+1,
        revision=restoration_plans.revision+1,updated_at=now()
    RETURNING to_jsonb(restoration_plans) INTO result;

    CALL restoration_note(m,rid,NULL,CASE WHEN old IS NULL THEN 'created' ELSE 'edited' END,
        CASE WHEN old IS NULL THEN 'Создан план восстановления' ELSE 'Изменены условия плана' END);
END $$;

