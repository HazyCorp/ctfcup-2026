SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir jobs/maintenance.sql
\ir jobs/simulate.sql
\ir jobs/tick.sql
\ir jobs/maintain.sql
\ir jobs/submit_event.sql
\ir jobs/replay_message.sql
