CREATE TABLE assets (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid NOT NULL,
 designation text NOT NULL, type text NOT NULL CHECK(type IN ('substation','transformer','bus','line','switch','consumer')),
 parameters jsonb NOT NULL DEFAULT '{}', restrictions text NOT NULL DEFAULT '',
 version integer NOT NULL DEFAULT 1 CHECK(version > 0), created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(organization_id,id), UNIQUE(organization_id,district_id,designation),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX assets_district_idx ON assets(organization_id,district_id);
CREATE TABLE incidents (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid NOT NULL,
 asset_id uuid NOT NULL, title text NOT NULL, description text NOT NULL DEFAULT '',
 priority text NOT NULL CHECK(priority IN ('low','normal','high','critical')), status text NOT NULL DEFAULT 'open' CHECK(status IN ('open','in_progress','resolved')),
 author_id uuid NOT NULL REFERENCES users(id), responsible_id uuid REFERENCES users(id), affected_consumers integer NOT NULL DEFAULT 0 CHECK(affected_consumers>=0),
 expected_restoration_at timestamptz, source_event_id uuid UNIQUE,
 version integer NOT NULL DEFAULT 1, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(organization_id,id), FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id), FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);
CREATE INDEX incidents_district_idx ON incidents(organization_id,district_id,status);
CREATE TABLE workorders (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid NOT NULL,
 incident_id uuid, title text NOT NULL, description text NOT NULL DEFAULT '', restrictions text NOT NULL DEFAULT '',
 author_id uuid NOT NULL REFERENCES users(id), assignee_id uuid NOT NULL REFERENCES users(id),
 scheduled_start timestamptz NOT NULL, scheduled_end timestamptz NOT NULL CHECK(scheduled_end>scheduled_start),
 status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','assigned','accepted','reported','closed','cancelled')),
 workflow_id text NOT NULL UNIQUE, pending_command uuid, version integer NOT NULL DEFAULT 1,
 report_file_id uuid, report_comment text, closure_comment text,
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(organization_id,id), FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id),
 FOREIGN KEY(organization_id,incident_id) REFERENCES incidents(organization_id,id)
);
CREATE INDEX workorders_district_idx ON workorders(organization_id,district_id,status);
CREATE INDEX workorders_assignee_idx ON workorders(organization_id,assignee_id,status);
CREATE TABLE workorder_assets (
 organization_id uuid NOT NULL, workorder_id uuid NOT NULL, asset_id uuid NOT NULL,
 PRIMARY KEY(workorder_id,asset_id),
 FOREIGN KEY(organization_id,workorder_id) REFERENCES workorders(organization_id,id),
 FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);
CREATE TABLE workflow_commands (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), entity_type text NOT NULL, entity_id uuid NOT NULL,
 action text NOT NULL, actor_id uuid NOT NULL REFERENCES users(id), request_hash text NOT NULL, payload jsonb NOT NULL,
 status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','applied','rejected')),
 created_at timestamptz NOT NULL DEFAULT now(), applied_at timestamptz
);
CREATE INDEX workflow_commands_entity_idx ON workflow_commands(organization_id,entity_type,entity_id,created_at);
CREATE TABLE asset_reservations (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL, asset_id uuid NOT NULL,
 entity_type text NOT NULL CHECK(entity_type IN ('workorder','switching','planned_outage')), entity_id uuid NOT NULL,
 starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL CHECK(ends_at>starts_at), active boolean NOT NULL DEFAULT true,
 UNIQUE(entity_type,entity_id,asset_id), FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);
CREATE INDEX asset_reservations_active_idx ON asset_reservations(organization_id,asset_id,starts_at,ends_at) WHERE active;
CREATE TABLE workflow_history (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), entity_type text NOT NULL, entity_id uuid NOT NULL,
 activity_id text NOT NULL UNIQUE, from_status text NOT NULL, to_status text NOT NULL, command_id uuid REFERENCES workflow_commands(id), created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX workflow_history_entity_idx ON workflow_history(organization_id,entity_type,entity_id,created_at);
CREATE TABLE topology_versions (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid NOT NULL,
 author_id uuid NOT NULL REFERENCES users(id), version integer NOT NULL DEFAULT 1, status text NOT NULL DEFAULT 'draft' CHECK(status IN ('draft','published','superseded')),
 nodes jsonb NOT NULL DEFAULT '[]', edges jsonb NOT NULL DEFAULT '[]', created_at timestamptz NOT NULL DEFAULT now(), published_at timestamptz,
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE UNIQUE INDEX topology_one_published_idx ON topology_versions(organization_id,district_id) WHERE status='published';
CREATE TABLE switching_programs (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid NOT NULL,
 title text NOT NULL, author_id uuid NOT NULL REFERENCES users(id), version integer NOT NULL DEFAULT 1,
 steps jsonb NOT NULL, status text NOT NULL DEFAULT 'draft' CHECK(status IN ('draft','approved','pending','running','completed','cancelled')),
 approved_version integer, approved_by uuid REFERENCES users(id), approved_at timestamptz,
 current_step integer NOT NULL DEFAULT 0, workflow_id text UNIQUE, pending_command uuid,
 scheduled_start timestamptz NOT NULL, scheduled_end timestamptz NOT NULL CHECK(scheduled_end>scheduled_start),
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(organization_id,id), CHECK(approved_by IS NULL OR approved_by<>author_id),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE TABLE planned_outages (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid NOT NULL,
 title text NOT NULL, author_id uuid NOT NULL REFERENCES users(id), version integer NOT NULL DEFAULT 1,
 status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','scheduled','active','completed','cancelled')),
 workflow_id text NOT NULL UNIQUE, pending_command uuid, scheduled_start timestamptz NOT NULL, scheduled_end timestamptz NOT NULL CHECK(scheduled_end>scheduled_start),
 asset_ids jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE TABLE shifts (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid NOT NULL,
 outgoing_user_id uuid NOT NULL REFERENCES users(id), incoming_user_id uuid REFERENCES users(id),
 summary text NOT NULL, snapshot jsonb NOT NULL, status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','accepted')),
 version integer NOT NULL DEFAULT 1, created_at timestamptz NOT NULL DEFAULT now(), accepted_at timestamptz,
 CHECK(incoming_user_id IS NULL OR incoming_user_id<>outgoing_user_id),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE TABLE files (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), district_id uuid,
 owner_type text NOT NULL CHECK(owner_type IN ('workorder','asset','incident')), owner_id uuid NOT NULL,
 filename text NOT NULL, content_type text NOT NULL, size_bytes bigint NOT NULL CHECK(size_bytes>=0 AND size_bytes<=20971520),
 sha256 char(64), status text NOT NULL CHECK(status IN ('pending','ready','failed')), object_key text NOT NULL UNIQUE,
 created_by uuid NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX files_owner_idx ON files(organization_id,owner_type,owner_id,status);
ALTER TABLE workorders ADD CONSTRAINT workorders_report_file_fk FOREIGN KEY(report_file_id) REFERENCES files(id);
