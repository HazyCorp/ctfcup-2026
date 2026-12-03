SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir oauth/clients.sql
\ir oauth/bearer.sql
\ir oauth/authorize.sql
\ir oauth/request.sql
