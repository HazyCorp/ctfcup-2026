SET search_path = portal, public;
ALTER TABLE oauth_codes ADD COLUMN IF NOT EXISTS authenticated_at timestamptz;
