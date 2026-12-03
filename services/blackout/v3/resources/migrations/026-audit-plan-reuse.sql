-- These statements have fixed access paths: their UUID parameters identify rows,
-- never change a range/selectivity choice. Cache the body plans across calls.
-- In particular, SQL-language functions with SET clauses otherwise replan their
-- bodies on every invocation. All functions remain SECURITY INVOKER.
CREATE OR REPLACE FUNCTION portal_audit_event(
  p_id uuid,p_organization uuid,p_district uuid,p_actor uuid,
  p_entity_type text,p_entity_id uuid,p_action text,p_details jsonb,p_traceparent text
) RETURNS void LANGUAGE plpgsql
SET search_path=pg_catalog,public,pg_temp
SET plan_cache_mode=force_generic_plan AS $$
BEGIN
  WITH event AS (
    INSERT INTO public.audit(id,organization_id,district_id,actor_id,entity_type,entity_id,action,details)
    VALUES(p_id,p_organization,p_district,p_actor,p_entity_type,p_entity_id,p_action,p_details)
    RETURNING id
  )
  INSERT INTO public.audit_deliveries(id,traceparent) SELECT id,p_traceparent FROM event;
END $$;

CREATE FUNCTION portal_claim_audit(p_token uuid)
RETURNS TABLE(id uuid,traceparent text,organization_id uuid,district_id uuid,
              entity_type text,entity_id uuid,action text)
LANGUAGE plpgsql SET search_path=pg_catalog,public,pg_temp
SET plan_cache_mode=force_generic_plan AS $$
BEGIN
  RETURN QUERY
  WITH ready AS (
    SELECT d.id FROM public.audit_deliveries d
    WHERE d.delivered_at IS NULL AND d.available_at<=now()
    ORDER BY d.available_at,d.id LIMIT 128 FOR UPDATE SKIP LOCKED
  ), claimed AS (
    UPDATE public.audit_deliveries d SET claim_token=p_token,attempts=d.attempts+1,
      available_at=now()+interval '15 seconds'
    FROM ready WHERE d.id=ready.id RETURNING d.id,d.traceparent
  )
  SELECT c.id,c.traceparent,a.organization_id,a.district_id,a.entity_type,a.entity_id,a.action
  FROM claimed c JOIN public.audit a ON a.id=c.id;
END $$;
REVOKE ALL ON FUNCTION portal_claim_audit(uuid) FROM PUBLIC;
