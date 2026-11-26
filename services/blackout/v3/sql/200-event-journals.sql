SET search_path = portal, public;

-- Historical actor/tenant IDs are provenance, not live object relationships.
-- Every writer gets these IDs from the authorized request or a validated queue
-- event. Application roles cannot write the tables directly. Rechecking these
-- same parents on each journal append creates cross-request tuple locks and
-- MultiXact/WAL traffic; it also prevents retaining history after parent removal.
-- Keep all domain-object, reservation, balance and command-history constraints.
ALTER TABLE audit DROP CONSTRAINT IF EXISTS audit_organization_id_fkey;
ALTER TABLE audit DROP CONSTRAINT IF EXISTS audit_actor_id_fkey;
ALTER TABLE audit DROP CONSTRAINT IF EXISTS audit_organization_id_district_id_fkey;

ALTER TABLE outbox DROP CONSTRAINT IF EXISTS outbox_organization_id_fkey;
ALTER TABLE outbox DROP CONSTRAINT IF EXISTS outbox_organization_id_district_id_fkey;

ALTER TABLE restoration_commands DROP CONSTRAINT IF EXISTS restoration_commands_organization_id_fkey;
ALTER TABLE restoration_commands DROP CONSTRAINT IF EXISTS restoration_commands_actor_id_fkey;

-- Encrypted data is incompressible. Avoid trying TOAST compression before
-- storing it externally; old ciphertext and all encryption formats remain valid.
ALTER TABLE file_contents ALTER COLUMN ciphertext SET STORAGE EXTERNAL;
