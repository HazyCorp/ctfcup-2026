CREATE TABLE simulator_incident_packets (
    event_id uuid PRIMARY KEY,
    packet_hash bytea NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX simulator_incident_packets_retention ON simulator_incident_packets(created_at);
