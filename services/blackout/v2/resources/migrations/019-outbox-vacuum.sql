-- Most outbox rows are immutable delivery history. Base vacuum triggering on
-- queue churn, rather than a percentage of that ever-growing history.
ALTER TABLE outbox SET (
  autovacuum_vacuum_scale_factor=0,
  autovacuum_vacuum_threshold=1000,
  autovacuum_vacuum_cost_delay=0
);
