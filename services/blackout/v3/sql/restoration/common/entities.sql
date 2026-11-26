CREATE OR REPLACE FUNCTION restoration_table(kind text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE kind
        WHEN 'plans' THEN 'restoration_plans'
        WHEN 'crews' THEN 'restoration_crews'
        WHEN 'vehicles' THEN 'restoration_vehicles'
        WHEN 'materials' THEN 'restoration_materials'
        WHEN 'warehouses' THEN 'restoration_warehouses'
        WHEN 'templates' THEN 'restoration_templates'
    END
$$;

CREATE OR REPLACE FUNCTION restoration_entity(m jsonb, kind text, entity_id uuid, locked boolean DEFAULT
    false)
RETURNS jsonb AS '$libdir/blackout_crypto', 'blackout_restoration_entity' LANGUAGE C PARALLEL UNSAFE;

CREATE OR REPLACE FUNCTION restoration_task(m jsonb, plan_id uuid, task_id uuid)
RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    doc jsonb;

BEGIN
    PERFORM restoration_entity(m,'plans',plan_id);

    SELECT to_jsonb(t) INTO doc FROM restoration_tasks t WHERE t.id=task_id AND t.plan_id=$2;

    IF doc IS NULL THEN
        PERFORM fail(404,'not_found');
    END IF;

    RETURN doc;
END $$;

