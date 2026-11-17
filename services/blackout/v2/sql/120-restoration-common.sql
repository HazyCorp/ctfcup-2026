SET search_path = portal, public;

-- Definitions are grouped by responsibility; keep this load order.
\ir restoration/common/validation.sql
\ir restoration/common/entities.sql
\ir restoration/common/permissions.sql
\ir restoration/common/events.sql
\ir restoration/common/listing.sql
\ir restoration/plans/detail.sql
\ir restoration/stock/balances.sql
