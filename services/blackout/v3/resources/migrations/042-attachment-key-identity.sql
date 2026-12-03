-- Only the initial binding may be written by the API. The database and
-- object store can then be restored independently of the runtime key file.
CREATE TABLE attachment_key_identity (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    fingerprint text NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$')
);
