ALTER TABLE failed_messages
  ADD COLUMN replay_payload jsonb,
  ADD COLUMN replay_available_at timestamptz,
  ADD COLUMN last_failed_at timestamptz;

-- Old timestamps recorded enqueue, even if the consumer later rejected the
-- packet. Recover the operator's correction when its original transaction
-- uniquely identifies the publication. The operator can retry it explicitly.
UPDATE failed_messages f SET replay_payload=(
  SELECT (array_agg(o.payload))[1] FROM outbox o WHERE o.destination='nats'
    AND o.organization_id=f.organization_id AND o.district_id=f.district_id
    AND o.subject=f.subject AND o.created_at=f.replayed_at HAVING count(*)=1
), last_failed_at=f.replayed_at, replayed_at=NULL WHERE f.replayed_at IS NOT NULL;

-- Recover attribution only for an existing matching organization and district.
UPDATE failed_messages f SET organization_id=d.organization_id, district_id=d.id
  FROM districts d WHERE f.organization_id IS NULL AND f.district_id IS NULL
    AND f.handler='ingest' AND f.subject ~ '^telemetry\.[^.]+\.[^.]+\.[A-Za-z0-9_-]{1,64}$'
    AND lower(split_part(f.subject,'.',2))=d.organization_id::text
    AND lower(split_part(f.subject,'.',3))=d.id::text;

CREATE INDEX failed_messages_replay_ready ON failed_messages(replay_available_at,id)
  WHERE replay_available_at IS NOT NULL;
ALTER TABLE failed_messages ADD CHECK (replay_available_at IS NULL OR
  (replayed_at IS NULL AND replay_payload IS NOT NULL AND organization_id IS NOT NULL AND district_id IS NOT NULL));

-- A future measurement still owns a bucket after its processing date ages out.
ALTER TABLE processed_events ADD COLUMN measured_at timestamptz;
INSERT INTO processed_events(handler,event_id,processed_at,measured_at)
  SELECT DISTINCT ON (event_id) 'telemetry', event_id, received_at, measured_at
  FROM (SELECT event_id,received_at,measured_at FROM telemetry_current UNION ALL
        SELECT event_id,received_at,measured_at FROM telemetry_history) t
  ORDER BY event_id, received_at
  ON CONFLICT(handler,event_id) DO UPDATE SET measured_at=excluded.measured_at;

CREATE OR REPLACE FUNCTION public.portal_prune_expired_state() RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
  DELETE FROM public.login_attempts WHERE attempted_at < now() - interval '1 day';
  DELETE FROM public.password_reset_codes WHERE expires_at < now() - interval '1 day';
  DELETE FROM public.spring_session WHERE expiry_time < (extract(epoch FROM now()) * 1000)::bigint;
  DELETE FROM public.failed_messages WHERE replay_available_at IS NULL
    AND coalesce(replayed_at,last_failed_at,created_at) < now() - interval '30 days';
  DELETE FROM public.simulator_incident_packets p WHERE p.created_at < now() - interval '38 days'
    AND NOT EXISTS (SELECT 1 FROM public.failed_messages f WHERE f.replay_available_at IS NOT NULL
      AND f.replay_payload ? 'incident' AND f.replay_payload->>'event_id'=p.event_id::text);
$$;
