SET search_path=portal,public;
SELECT NOT EXISTS (SELECT FROM schema_migrations WHERE name='380-anonymous-sessions.sql') AS install_anonymous_budget \gset
\if :install_anonymous_budget
ALTER TABLE sessions ADD COLUMN anonymous_peer text;
CREATE INDEX sessions_anonymous_expiry ON sessions(expires_at) WHERE user_id IS NULL;
CREATE INDEX sessions_anonymous_peer ON sessions(anonymous_peer,expires_at) WHERE user_id IS NULL;
UPDATE sessions SET expires_at=least(expires_at,created_at+interval '10 minutes') WHERE user_id IS NULL;
INSERT INTO schema_migrations(name) VALUES ('380-anonymous-sessions.sql');
\endif
