-- Spring Authorization Server checks uniqueness before inserting each client.
-- Client secrets are encoded hashes, but the check still compares the complete
-- stored value. Keep this lookup bounded as integrations accumulate.
CREATE INDEX IF NOT EXISTS oauth2_client_secret_idx ON oauth2_registered_client (client_secret)
WHERE client_secret IS NOT NULL;
