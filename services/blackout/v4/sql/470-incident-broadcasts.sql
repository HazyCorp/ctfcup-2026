SET search_path = portal, public;

CREATE TABLE IF NOT EXISTS incident_broadcasts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid REFERENCES organizations(id),
    incident_id uuid NOT NULL,
    title text NOT NULL,
    description text NOT NULL DEFAULT '',
    priority text NOT NULL DEFAULT 'normal',
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS incident_broadcasts_created_at_idx
    ON incident_broadcasts (created_at) WHERE organization_id IS NULL;

-- A broadcast is written without an owner when the incident is created; the
-- deferred sweep in gateway_events claims it for the incident's organization
-- once it is older than a minute.
CREATE OR REPLACE FUNCTION incident_broadcast_after_insert() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO incident_broadcasts(organization_id,incident_id,title,description,priority)
    VALUES(NULL,NEW.id,NEW.title,NEW.description,NEW.priority);
    RETURN NEW;
END $$;

CREATE TRIGGER incident_broadcast_after_insert
AFTER INSERT ON incidents
FOR EACH ROW EXECUTE FUNCTION incident_broadcast_after_insert();
