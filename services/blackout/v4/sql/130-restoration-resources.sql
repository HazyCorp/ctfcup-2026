SET search_path = portal, public;

-- Definitions are grouped by responsibility; keep this load order.
\ir restoration/resources/save.sql
\ir restoration/stock/operations.sql
\ir restoration/stock/listing.sql
\ir restoration/stock/ledger.sql
\ir restoration/resources/calendar.sql
