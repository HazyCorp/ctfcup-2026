CREATE TABLE owner_recovery_codes (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    code_hash char(64) NOT NULL UNIQUE
);
