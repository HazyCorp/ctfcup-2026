SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir auth/profile.sql
\ir auth/sessions.sql
\ir auth/memberships.sql
\ir auth/recovery.sql
\ir auth/request.sql
