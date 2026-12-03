CREATE FUNCTION public.portal_maintain_history_partitions(raw_days integer) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp SET timezone = 'UTC' AS $$
DECLARE
  day date;
  child name;
BEGIN
  IF raw_days IS NOT NULL AND raw_days NOT BETWEEN 1 AND 3650 THEN
    RAISE EXCEPTION 'Invalid retention period' USING ERRCODE = '22023';
  END IF;
  PERFORM pg_advisory_xact_lock(734967203);
  FOR day IN SELECT current_date + n FROM generate_series(0, 7) AS n LOOP
    child := 'telemetry_history_' || to_char(day, 'YYYYMMDD');
    IF to_regclass(format('public.%I', child)) IS NULL THEN
      EXECUTE format('CREATE TABLE public.%I PARTITION OF public.telemetry_history FOR VALUES FROM (%L) TO (%L)',
                     child, day::timestamptz, (day + 1)::timestamptz);
    END IF;
  END LOOP;
  IF raw_days IS NOT NULL THEN
    FOR child IN
      SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
      WHERE i.inhparent = 'public.telemetry_history'::regclass AND c.relnamespace = 'public'::regnamespace
        AND c.relname ~ '^telemetry_history_[0-9]{8}$'
        AND right(c.relname, 8) COLLATE "C" < to_char(current_date - raw_days, 'YYYYMMDD') COLLATE "C"
    LOOP
      EXECUTE format('DROP TABLE public.%I', child);
    END LOOP;
  END IF;
END $$;
REVOKE ALL ON FUNCTION public.portal_maintain_history_partitions(integer) FROM PUBLIC;
