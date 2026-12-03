-- Readiness is transient. Workflow commands and their acknowledgements stay
-- in the durable inbox even if PostgreSQL clears this table on crash recovery.
CREATE UNLOGGED TABLE workflow_stream_workers (
    worker_id uuid PRIMARY KEY,
    active_partitions integer NOT NULL,
    observed_at timestamptz NOT NULL
);
