CREATE OR REPLACE FUNCTION readiness() RETURNS jsonb LANGUAGE sql STABLE AS $$
    SELECT response(jsonb_build_object('status',CASE WHEN heartbeat>now()-interval '15 seconds' THEN 'ready'
        ELSE
            'degraded' END,
    'dependencies',jsonb_build_object('postgres','ready','nginx_worker',CASE WHEN heartbeat>now()-interval
        '15 seconds' THEN 'ready' ELSE 'waiting' END,'telemetry_history','ready','attachments','ready')),
    CASE WHEN heartbeat>now()-interval '15 seconds' THEN 200 ELSE 503 END) FROM runtime WHERE id=true
$$;
