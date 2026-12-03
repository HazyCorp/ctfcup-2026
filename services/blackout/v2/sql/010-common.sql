SET search_path = portal, public;
-- Definitions are grouped by responsibility; keep this load order.
\ir common/uuid.sql
\ir common/validation.sql
\ir common/tokens.sql
\ir common/response.sql
\ir common/access.sql
\ir common/entities.sql
\ir common/audit.sql
\ir common/people.sql
\ir common/reservations.sql
\ir common/topology.sql
\ir common/listing.sql
\ir common/encoding.sql
