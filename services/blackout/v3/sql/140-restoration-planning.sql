SET search_path = portal, public;

-- Definitions are grouped by responsibility; keep this load order.
\ir restoration/plans/save.sql
\ir restoration/tasks/save.sql
\ir restoration/tasks/delete.sql
\ir restoration/plans/analysis.sql
