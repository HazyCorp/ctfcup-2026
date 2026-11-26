SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir http/csv.sql
\ir http/readiness.sql
\ir http/handlers/audit.sql
\ir http/handlers/auth.sql
\ir http/handlers/clients.sql
\ir http/handlers/districts.sql
\ir http/handlers/document.sql
\ir http/handlers/events.sql
\ir http/handlers/export.sql
\ir http/handlers/failed_messages.sql
\ir http/handlers/files.sql
\ir http/handlers/integration_assets.sql
\ir http/handlers/integration_telemetry.sql
\ir http/handlers/measurements.sql
\ir http/handlers/members.sql
\ir http/handlers/metrics.sql
\ir http/handlers/oauth.sql
\ir http/handlers/replay.sql
\ir http/handlers/restoration.sql
\ir http/handlers/telemetry.sql
\ir http/route.sql
\ir http/entrypoint.sql
