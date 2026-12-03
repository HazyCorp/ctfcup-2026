-- Retention must never give a background process access to unexpired credentials.
CREATE FUNCTION public.portal_prune_expired_state() RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
  DELETE FROM public.login_attempts WHERE attempted_at < now() - interval '1 day';
  DELETE FROM public.password_reset_codes WHERE expires_at < now() - interval '1 day';
  DELETE FROM public.spring_session WHERE expiry_time < (extract(epoch FROM now()) * 1000)::bigint;
  DELETE FROM public.failed_messages WHERE created_at < now() - interval '30 days';
  DELETE FROM public.simulator_incident_packets WHERE created_at < now() - interval '38 days';
$$;
REVOKE ALL ON FUNCTION public.portal_prune_expired_state() FROM PUBLIC;

-- Workflow activities only need the number of steps to advance the program.
CREATE VIEW public.portal_switching_projection AS
SELECT id, organization_id, district_id, author_id, status, current_step, pending_command,
       version, scheduled_end, updated_at, jsonb_array_length(steps) AS step_count
FROM public.switching_programs;
