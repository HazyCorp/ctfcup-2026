CREATE OR REPLACE FUNCTION readiness() RETURNS jsonb LANGUAGE sql STABLE AS $$
    SELECT response(jsonb_build_object('status',CASE WHEN heartbeat>now()-interval '15 seconds' THEN 'ready'
        ELSE
            'degraded' END,
    'dependencies',jsonb_build_object('postgres','ready','nginx_worker',CASE WHEN heartbeat>now()-interval
        '15 seconds' THEN 'ready' ELSE 'waiting' END,'telemetry_history','ready','attachments','ready')),
    CASE WHEN heartbeat>now()-interval '15 seconds' THEN 200 ELSE 503 END) FROM runtime WHERE id=true
$$;

CREATE OR REPLACE FUNCTION maintenance_health(OUT age_seconds bigint, OUT status text)
LANGUAGE sql STABLE AS $$
    SELECT age_seconds, CASE WHEN age_seconds IS NULL THEN 'unknown'
                             WHEN age_seconds >= 180 THEN 'stale' ELSE 'ready' END
    FROM (SELECT CASE WHEN isfinite(maintained_at)
                      THEN greatest(0, floor(extract(epoch FROM now()-maintained_at))::bigint)
                 END AS age_seconds FROM runtime WHERE id) age
$$;

CREATE OR REPLACE FUNCTION diagnostics() RETURNS jsonb LANGUAGE sql STABLE AS $$
    SELECT jsonb_set(readiness(), '{body,maintenance}', to_jsonb(m))
    FROM maintenance_health() m
$$;
