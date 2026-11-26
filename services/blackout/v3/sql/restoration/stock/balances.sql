CREATE OR REPLACE PROCEDURE restoration_stock_delta(
    m jsonb, warehouse_id uuid, material_id uuid, plan_id uuid, task_id uuid,
    kind text, quantity numeric, on_hand_delta numeric, reserved_delta numeric,
    reference text, operation_id uuid
) LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    s restoration_stock;
    did uuid;

BEGIN
    SELECT district_id INTO did FROM restoration_warehouses w WHERE w.id=warehouse_id;

    BEGIN
        -- The usual path needs one UPDATE with its row lock and constraints.
        -- Only a missing balance needs insertion; retry after ON CONFLICT also
        -- handles another transaction creating the same balance concurrently.
        LOOP
            UPDATE restoration_stock AS balance
            SET on_hand=balance.on_hand+on_hand_delta,
              reserved=balance.reserved+reserved_delta,
              version=balance.version+1,updated_at=now()
            WHERE balance.warehouse_id=$2 AND balance.material_id=$3
            RETURNING * INTO s;
            EXIT WHEN FOUND;

            INSERT INTO restoration_stock(warehouse_id,material_id) VALUES(warehouse_id,material_id)
              ON CONFLICT DO NOTHING;
        END LOOP;
    EXCEPTION WHEN check_violation THEN
        PERFORM fail(409,'stock_shortage','Недостаточно свободного остатка на складе');
    END;
    INSERT INTO restoration_ledger(organization_id,district_id,warehouse_id,material_id,plan_id,task_id,
      kind,quantity,on_hand_delta,reserved_delta,balance_after,reserved_after,actor_id,reference,operation_id,resource_labels)
    VALUES((m->>'organization_id')::uuid,did,warehouse_id,material_id,plan_id,task_id,
      kind,quantity,on_hand_delta,reserved_delta,s.on_hand,s.reserved,
      (m->>'user_id')::uuid,reference,operation_id,restoration_stock_labels(warehouse_id,material_id));
END $$;

CREATE OR REPLACE PROCEDURE restoration_release(m jsonb, plan_id uuid, operation_id uuid)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    r record;

BEGIN
    FOR r IN SELECT n.* FROM restoration_requirements n JOIN restoration_tasks t ON t.id=n.task_id
        WHERE t.plan_id=$2 AND n.reserved>0 ORDER BY n.warehouse_id,n.material_id,n.id LOOP
        CALL restoration_stock_delta(m,r.warehouse_id,r.material_id,plan_id,r.task_id,
            'release',r.reserved,0,-r.reserved,'Освобождение резерва плана',operation_id);

        UPDATE restoration_requirements SET reserved=0 WHERE id=r.id;
    END LOOP;
END $$;
