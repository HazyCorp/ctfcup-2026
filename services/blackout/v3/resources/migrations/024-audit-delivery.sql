-- Audit is the immutable source of domain notifications. Keep delivery state
-- separately: no second JSON document, tenant/district FK set or subject index.
-- Existing outbox rows keep their format and are drained by the legacy publisher.
CREATE TABLE audit_deliveries (
  id uuid PRIMARY KEY REFERENCES audit(id),
  traceparent text,
  attempts integer NOT NULL DEFAULT 0 CHECK(attempts >= 0),
  available_at timestamptz NOT NULL DEFAULT now(),
  claim_token uuid,
  delivered_at timestamptz,
  last_error_code text,
  CHECK(delivered_at IS NULL OR claim_token IS NULL)
) WITH (fillfactor=80,autovacuum_vacuum_scale_factor=0,
        autovacuum_vacuum_threshold=1000,autovacuum_vacuum_cost_delay=0);
CREATE INDEX audit_deliveries_ready_idx ON audit_deliveries(available_at,id)
  WHERE delivered_at IS NULL;

CREATE FUNCTION portal_audit_event(
  p_id uuid,p_organization uuid,p_district uuid,p_actor uuid,
  p_entity_type text,p_entity_id uuid,p_action text,p_details jsonb,p_traceparent text
) RETURNS void LANGUAGE sql SET search_path=pg_catalog,public,pg_temp AS $$
  WITH event AS (
    INSERT INTO audit(id,organization_id,district_id,actor_id,entity_type,entity_id,action,details)
    VALUES(p_id,p_organization,p_district,p_actor,p_entity_type,p_entity_id,p_action,p_details)
    RETURNING id
  )
  INSERT INTO audit_deliveries(id,traceparent) SELECT id,p_traceparent FROM event;
$$;
REVOKE ALL ON FUNCTION portal_audit_event(uuid,uuid,uuid,uuid,text,uuid,text,jsonb,text) FROM PUBLIC;
