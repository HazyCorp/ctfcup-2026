SET search_path = portal, public;

-- Definitions are grouped by responsibility; keep this load order.
\ir restoration/http/route.sql
\ir restoration/http/commands.sql
