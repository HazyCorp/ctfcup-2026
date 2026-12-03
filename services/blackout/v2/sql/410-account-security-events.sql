SET search_path=portal,public;
-- Account events without an active organization stay out of tenant journals.
CREATE TABLE IF NOT EXISTS account_security_events (
  id uuid PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES users(id),
  action text NOT NULL CHECK (action='password_changed'),
  created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
