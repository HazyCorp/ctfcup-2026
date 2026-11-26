SET search_path = portal, public;

-- Older tasks have no evidence of who led the crew or its size at start.
ALTER TABLE restoration_tasks ADD COLUMN IF NOT EXISTS crew_at_start jsonb;
ALTER TABLE restoration_tasks ADD COLUMN IF NOT EXISTS previous_leader_ids uuid[] NOT NULL DEFAULT '{}';

-- The membership projection used by these helpers is installed in migration 210.
\ir restoration/resources/leader.sql
