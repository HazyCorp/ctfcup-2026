CREATE OR REPLACE FUNCTION restoration_overview(m jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    counts jsonb;
    attention jsonb;
    receipts jsonb;
    stock jsonb;

BEGIN
    SELECT jsonb_build_object('draft',count(*) FILTER(WHERE status='draft'),
        'submitted',count(*) FILTER(WHERE status='submitted'),'approved',count(*) FILTER(WHERE
            status='approved'),
        'active',count(*) FILTER(WHERE status='active'),'completed',count(*) FILTER(WHERE status='completed'),
        'cancelled',count(*) FILTER(WHERE status='cancelled')) INTO counts
      FROM restoration_plans WHERE organization_id=(m->>'organization_id')::uuid AND visible(m,district_id);
    SELECT coalesce(jsonb_agg(to_jsonb(r)),'[]') INTO attention FROM (
        SELECT t.id,t.plan_id,p.title AS plan_title,t.title,t.status,t.progress,t.planned_end,t.block_reason,
            c.name AS crew_name,t.status NOT IN ('completed','cancelled') AND t.planned_end<now() AS overdue
        FROM restoration_tasks t JOIN restoration_plans p ON p.id=t.plan_id LEFT JOIN restoration_crews c ON
            c.id=t.crew_id
        WHERE p.organization_id=(m->>'organization_id')::uuid AND visible(m,p.district_id) AND
            p.status='active'
          AND t.status NOT IN ('completed','cancelled')
          AND (t.status IN ('blocked','review') OR t.planned_end<now())
        ORDER BY CASE t.status WHEN 'blocked' THEN 0 WHEN 'review' THEN 1 ELSE 2 END,t.planned_end,t.id LIMIT
            100
    ) r;
    stock=restoration_stock_list(m,'{}');
    SELECT coalesce(jsonb_agg(j),'[]') INTO receipts FROM jsonb_array_elements(stock->'items') j WHERE
        (j->>'below_minimum')::boolean;

    RETURN jsonb_build_object('counts',counts,'attention',attention,'replenishment',receipts,'generated_at',
        now());
END $$;

