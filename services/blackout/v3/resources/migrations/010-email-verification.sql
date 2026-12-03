-- Reserve a verification flag on user identities. A mailbox that has never been
-- confirmed cannot be attached to another organization by an administrator.
ALTER TABLE users ADD COLUMN email_verified boolean NOT NULL DEFAULT false;
