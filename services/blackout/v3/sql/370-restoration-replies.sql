SET search_path=portal,public;
SELECT NOT EXISTS (SELECT FROM schema_migrations WHERE name='370-restoration-replies.sql') AS install_reply_budget \gset
\if :install_reply_budget
ALTER TABLE restoration_commands ALTER COLUMN response DROP NOT NULL;
ALTER TABLE restoration_commands ADD COLUMN response_bytes integer;
UPDATE restoration_commands SET response_bytes=pg_column_size(response);
CREATE INDEX restoration_command_replies ON restoration_commands(organization_id,created_at DESC,actor_id,command_id)
  WHERE response IS NOT NULL;
CREATE INDEX restoration_approval_pages ON restoration_approvals(plan_id,created_at DESC,id DESC);
WITH ranked AS (
    SELECT organization_id,actor_id,command_id,row_number() OVER w AS n,sum(response_bytes) OVER w AS bytes
    FROM restoration_commands WINDOW w AS
        (PARTITION BY organization_id ORDER BY created_at DESC,actor_id,command_id ROWS UNBOUNDED PRECEDING)
)
UPDATE restoration_commands c SET response=NULL,response_bytes=NULL FROM ranked r
WHERE (c.organization_id,c.actor_id,c.command_id)=(r.organization_id,r.actor_id,r.command_id)
    AND (r.n>128 OR r.bytes>33554432);
INSERT INTO schema_migrations(name) VALUES ('370-restoration-replies.sql');
\endif
