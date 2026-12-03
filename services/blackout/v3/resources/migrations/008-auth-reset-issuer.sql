ALTER TABLE password_reset_codes ADD COLUMN issued_by uuid REFERENCES users(id);
-- A pre-migration unconsumed code has no verifiable issuing administrator.
UPDATE password_reset_codes SET used_at=now() WHERE used_at IS NULL AND issued_by IS NULL;
