SET search_path = portal, public;
CREATE TABLE IF NOT EXISTS owner_recovery_codes (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    code_hash text NOT NULL UNIQUE
);
