SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir telemetry/submit_telemetry.sql
\ir telemetry/ingest_telemetry.sql
\ir telemetry/measurement_history.sql
\ir telemetry/telemetry_request.sql
