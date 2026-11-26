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
