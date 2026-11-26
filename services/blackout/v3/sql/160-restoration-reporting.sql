SET search_path = portal, public;

-- Definitions are grouped by responsibility; keep this load order.
\ir restoration/templates/save.sql
\ir restoration/templates/instantiate.sql
\ir restoration/reports/plan.sql
\ir restoration/reports/overview.sql
\ir restoration/reports/export.sql
