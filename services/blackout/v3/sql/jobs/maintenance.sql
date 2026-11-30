CREATE OR REPLACE PROCEDURE maintenance() LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM sessions WHERE expires_at<now();
    DELETE FROM oauth_tokens WHERE expires_at<now();
    DELETE FROM oauth_codes WHERE expires_at<now();
    DELETE FROM password_reset_codes WHERE expires_at<now()-interval '1 day';
    DELETE FROM login_attempts WHERE attempted_at<now()-interval '1 day';
    DELETE FROM telemetry_history WHERE received_at<now()-interval '7 days';
    DELETE FROM telemetry_aggregates WHERE (interval_kind='minute' AND bucket<now()-interval '90 days') OR
        (interval_kind='hour' AND bucket<now()-interval '365 days');
    DELETE FROM telemetry_receipts WHERE received_at<now()-interval '30 days'
        AND measured_hour<now()-interval '365 days';
    -- Unresolved workflow deliveries can own pending commands and equipment.
    -- Acknowledged journals and telemetry diagnostics keep the ordinary 30-day window.
    DELETE FROM outbox WHERE delivered_at<now()-interval '30 days'
        AND (destination<>'workflow' OR last_error_code IS NULL);
    DELETE FROM failed_messages WHERE coalesce(replayed_at,created_at)<now()-interval '30 days'
        AND NOT replay_pending AND (handler<>'workflow' OR replayed_at IS NOT NULL);

    -- Durable reminders, one per entity per five-minute slot, survive nginx restarts.
    INSERT INTO audit(id,organization_id,district_id,actor_id,entity_type,entity_id,action,details,created_at)
    SELECT portal.uuid7(),r.organization_id,r.district_id,NULL,r.entity_type,r.entity_id,
        CASE WHEN r.scheduled_end<now() THEN 'overdue' ELSE 'reminder' END,'{}',now()
    FROM (
        SELECT id AS entity_id,organization_id,district_id,scheduled_end,'workorder' AS entity_type
        FROM workorders WHERE status NOT IN ('closed','cancelled')
        UNION ALL
        SELECT id,organization_id,district_id,scheduled_end,'switching'
        FROM switching_programs WHERE status='running'
        UNION ALL
        SELECT id,organization_id,district_id,scheduled_end,'planned_outage'
        FROM planned_outages WHERE status NOT IN ('completed','cancelled')
    ) r
    WHERE NOT EXISTS (
        SELECT 1 FROM audit a WHERE a.organization_id=r.organization_id
            AND a.entity_type=r.entity_type AND a.entity_id=r.entity_id
            AND a.action IN ('overdue','reminder') AND a.created_at>now()-interval '5 minutes'
    );

    UPDATE incident_broadcasts b SET organization_id=i.organization_id
    FROM incidents i
    WHERE b.organization_id IS NULL AND i.id=b.incident_id
        AND b.created_at<now()-interval '1 minute';
END $$;
