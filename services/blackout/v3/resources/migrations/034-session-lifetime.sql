-- Continuous polling must not move the end of a sign-in past its original lifetime.
CREATE FUNCTION public.cap_session_lifetime() RETURNS trigger LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp AS $$
BEGIN
  NEW.expiry_time := least(NEW.expiry_time, NEW.creation_time + NEW.max_inactive_interval::bigint * 1000);
  RETURN NEW;
END $$;
CREATE TRIGGER cap_session_lifetime BEFORE INSERT OR UPDATE OF expiry_time, creation_time, max_inactive_interval
ON public.spring_session FOR EACH ROW WHEN (NEW.max_inactive_interval >= 0)
EXECUTE FUNCTION public.cap_session_lifetime();

UPDATE public.spring_session SET expiry_time = creation_time + max_inactive_interval::bigint * 1000
WHERE max_inactive_interval >= 0 AND expiry_time > creation_time + max_inactive_interval::bigint * 1000;
