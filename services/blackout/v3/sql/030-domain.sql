SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir domain/validate_document.sql
\ir domain/create_document.sql
\ir domain/update_document.sql
\ir domain/approve_document.sql
\ir domain/topology_impact.sql
