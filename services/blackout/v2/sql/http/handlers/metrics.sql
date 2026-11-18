CREATE OR REPLACE PROCEDURE gateway_metrics(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    text_body text;

BEGIN
    text_body='portal_up 1'||E'\n'||'portal_database_bytes '||pg_database_size(current_database())||E'\n'||
        'portal_outbox_pending '||(SELECT count(*) FROM outbox WHERE delivered_at IS NULL)||E'\n'||
        'portal_failed_messages '||(SELECT count(*) FROM failed_messages WHERE replayed_at
            IS NULL)||E'\n'||
        'portal_files_bytes '||(SELECT coalesce(sum(size_bytes),0) FROM files WHERE
            status='ready')||E'\n'||
        'portal_worker_heartbeat_age_seconds '||(SELECT extract(epoch FROM now()-heartbeat) FROM
            runtime)||E'\n'||
        (SELECT 'portal_maintenance_age_seconds '||coalesce(age_seconds::text,'NaN')||E'\n'||
                'portal_maintenance_ready '||CASE WHEN status='ready' THEN '1' ELSE '0' END||E'\n'
         FROM maintenance_health());

    result=jsonb_build_object('status',200,'type','text/plain; version=0.0.4','text',text_body);
    RETURN;
END $$;
