CREATE TABLE failed_messages (
 id uuid PRIMARY KEY,
 organization_id uuid REFERENCES organizations(id), district_id uuid,
 handler text NOT NULL, subject text NOT NULL, payload_base64 text NOT NULL,
 error_code text NOT NULL, deliveries integer NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), replayed_at timestamptz, replayed_by uuid REFERENCES users(id),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX failed_messages_org_idx ON failed_messages(organization_id,created_at DESC);
