CREATE OR REPLACE FUNCTION restoration_calendar(m jsonb, q jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    starts timestamptz=coalesce(nullif(q->>'from','')::timestamptz,date_trunc('day',now()));
    ends timestamptz;
    rows jsonb;
    did uuid=nullif(q->>'district_id','')::uuid;

BEGIN
    ends=coalesce(nullif(q->>'to','')::timestamptz,starts+interval '7 days');

    IF ends<=starts OR ends-starts>interval '93 days' THEN
        PERFORM fail(400,'invalid_schedule');
    END IF;

    IF did IS NOT NULL THEN
        PERFORM district(m,did);
    END IF;

    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO rows FROM (
        SELECT t.id,t.plan_id,p.title AS plan_title,p.status AS plan_status,p.district_id,
            t.title,t.status,t.crew_id,c.name AS crew_name,t.vehicle_id,v.name AS vehicle_name,
            t.planned_start,t.planned_end,t.started_at,t.finished_at,t.accepted_at,
            t.status IN ('running','blocked','review') AS occupied,
            p.status IN ('approved','active','completed') OR t.started_at IS NOT NULL AS committed
        FROM restoration_tasks t JOIN restoration_plans p ON p.id=t.plan_id
          LEFT JOIN restoration_crews c ON c.id=t.crew_id LEFT JOIN restoration_vehicles v ON
              v.id=t.vehicle_id
        WHERE p.organization_id=(m->>'organization_id')::uuid AND visible(m,p.district_id)
          AND (did IS NULL OR p.district_id=did) AND t.status<>'cancelled'
          AND ((p.status<>'cancelled' AND t.planned_start<ends AND t.planned_end>starts)
            OR (t.started_at<ends AND (t.status IN ('running','blocked','review') OR t.accepted_at>starts)))
        ORDER BY occupied DESC,t.planned_start,t.sequence,t.id LIMIT 1000
    ) r;

    RETURN jsonb_build_object('from',starts,'to',ends,'items',rows,'limit',1000);
END $$;
