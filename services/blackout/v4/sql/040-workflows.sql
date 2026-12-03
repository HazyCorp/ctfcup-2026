SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir workflows/storage.sql
\ir workflows/enqueue_command.sql
\ir workflows/project_workflow.sql
