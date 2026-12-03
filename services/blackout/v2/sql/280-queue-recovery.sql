SET search_path=portal,public;

ALTER TABLE failed_messages ADD COLUMN IF NOT EXISTS replay_pending boolean NOT NULL DEFAULT false;

DO $$
BEGIN
    INSERT INTO schema_migrations(name) VALUES('280-queue-recovery.sql') ON CONFLICT DO NOTHING;
    IF NOT FOUND THEN
        RETURN;
    END IF;

    -- Earlier replay recorded success when the request was submitted, including
    -- attempts still queued and retries that later exhausted their allowance.
    UPDATE failed_messages f SET replayed_at=NULL,replay_pending=o.delivered_at IS NULL,
        error_code=coalesce(o.last_error_code,f.error_code),
        payload_base64=encode(convert_to(o.payload::text,'UTF8'),'base64'),
        deliveries=CASE WHEN o.delivered_at IS NULL THEN f.deliveries ELSE f.deliveries+o.attempts END
        FROM outbox o WHERE f.id=o.id AND f.replayed_at IS NOT NULL
            AND (o.delivered_at IS NULL OR o.last_error_code IS NOT NULL);
END $$;
