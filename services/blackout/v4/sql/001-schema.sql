CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE SCHEMA portal;
SET search_path = portal, public;

CREATE TABLE users (
    id uuid PRIMARY KEY,
    email text NOT NULL UNIQUE CHECK (email = lower(trim(email)) AND length(email) BETWEEN 3 AND 254),
    display_name text NOT NULL CHECK (length(trim(display_name)) BETWEEN 1 AND 120),
    password_hash text NOT NULL,
    must_change_password boolean NOT NULL DEFAULT false,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE organizations (
    id uuid PRIMARY KEY,
    name text NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 200),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE districts (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    name text NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 200),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, id),
    UNIQUE (organization_id, name)
);

CREATE TABLE memberships (
    user_id uuid NOT NULL REFERENCES users(id),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    all_districts boolean NOT NULL DEFAULT false,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, organization_id)
);
CREATE INDEX memberships_organization_idx ON memberships (organization_id, user_id);

CREATE TABLE membership_roles (
    user_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    role text NOT NULL CHECK (role IN ('dispatcher','senior_dispatcher','engineer','crew_lead','org_admin')),
    PRIMARY KEY (user_id, organization_id, role),
    FOREIGN KEY (user_id, organization_id) REFERENCES memberships(user_id, organization_id) ON DELETE CASCADE
);

CREATE TABLE membership_districts (
    user_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    district_id uuid NOT NULL,
    PRIMARY KEY (user_id, organization_id, district_id),
    FOREIGN KEY (user_id, organization_id) REFERENCES memberships(user_id, organization_id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, district_id) REFERENCES districts(organization_id, id)
);
CREATE INDEX membership_districts_district_idx ON membership_districts (organization_id, district_id);

CREATE TABLE audit (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid,
    actor_id uuid REFERENCES users(id),
    entity_type text NOT NULL,
    entity_id uuid NOT NULL,
    action text NOT NULL,
    details jsonb NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, district_id) REFERENCES districts(organization_id, id)
);
CREATE INDEX audit_organization_time_idx ON audit (organization_id, created_at DESC, id);
CREATE INDEX audit_entity_idx ON audit (organization_id, entity_type, entity_id, created_at);

CREATE TABLE outbox (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid,
    destination text NOT NULL CHECK (destination IN ('nats','temporal')),
    subject text NOT NULL,
    payload jsonb NOT NULL,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    available_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    delivered_at timestamptz,
    last_error_code text,
    FOREIGN KEY (organization_id, district_id) REFERENCES districts(organization_id, id)
);
CREATE INDEX outbox_pending_idx ON outbox (available_at, created_at) WHERE delivered_at IS NULL;

CREATE TABLE processed_events (
    handler text NOT NULL,
    event_id uuid NOT NULL,
    processed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (handler, event_id)
);

CREATE TABLE bootstrap_state (
    phase text PRIMARY KEY,
    completed_at timestamptz NOT NULL DEFAULT now(),
    details jsonb NOT NULL DEFAULT '{}'
);

CREATE TABLE assets (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL,
    designation text NOT NULL,
    type text NOT NULL CHECK(type IN ('substation','transformer','bus','line','switch','consumer')),
    parameters jsonb NOT NULL DEFAULT '{}',
    restrictions text NOT NULL DEFAULT '',
    version integer NOT NULL DEFAULT 1 CHECK(version > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(organization_id,id),
    UNIQUE(organization_id,district_id,designation),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX assets_district_idx ON assets(organization_id,district_id);

CREATE TABLE incidents (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL,
    asset_id uuid NOT NULL,
    title text NOT NULL,
    description text NOT NULL DEFAULT '',
    priority text NOT NULL CHECK(priority IN ('low','normal','high','critical')),
    status text NOT NULL DEFAULT 'open' CHECK(status IN ('open','in_progress','resolved')),
    author_id uuid NOT NULL REFERENCES users(id),
    responsible_id uuid REFERENCES users(id),
    affected_consumers integer NOT NULL DEFAULT 0 CHECK(affected_consumers>=0),
    expected_restoration_at timestamptz,
    source_event_id uuid UNIQUE,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(organization_id,id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id),
    FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);
CREATE INDEX incidents_district_idx ON incidents(organization_id,district_id,status);

CREATE TABLE workorders (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL,
    incident_id uuid,
    title text NOT NULL,
    description text NOT NULL DEFAULT '',
    restrictions text NOT NULL DEFAULT '',
    author_id uuid NOT NULL REFERENCES users(id),
    assignee_id uuid NOT NULL REFERENCES users(id),
    scheduled_start timestamptz NOT NULL,
    scheduled_end timestamptz NOT NULL CHECK(scheduled_end>scheduled_start),
    status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','assigned','accepted','reported',
        'closed','cancelled')),
    workflow_id text NOT NULL UNIQUE,
    pending_command uuid,
    version integer NOT NULL DEFAULT 1,
    report_file_id uuid,
    report_comment text,
    closure_comment text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(organization_id,id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id),
    FOREIGN KEY(organization_id,incident_id) REFERENCES incidents(organization_id,id)
);
CREATE INDEX workorders_district_idx ON workorders(organization_id,district_id,status);
CREATE INDEX workorders_assignee_idx ON workorders(organization_id,assignee_id,status);

CREATE TABLE workorder_assets (
    organization_id uuid NOT NULL,
    workorder_id uuid NOT NULL,
    asset_id uuid NOT NULL,
    PRIMARY KEY(workorder_id,asset_id),
    FOREIGN KEY(organization_id,workorder_id) REFERENCES workorders(organization_id,id),
    FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);

CREATE TABLE workflow_commands (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    entity_type text NOT NULL,
    entity_id uuid NOT NULL,
    action text NOT NULL,
    actor_id uuid NOT NULL REFERENCES users(id),
    request_hash text NOT NULL,
    payload jsonb NOT NULL,
    status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','applied','rejected')),
    created_at timestamptz NOT NULL DEFAULT now(),
    applied_at timestamptz
);
CREATE INDEX workflow_commands_entity_idx ON workflow_commands(organization_id,entity_type,entity_id,
    created_at);

CREATE TABLE asset_reservations (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    asset_id uuid NOT NULL,
    entity_type text NOT NULL CHECK(entity_type IN ('workorder','switching','planned_outage')),
    entity_id uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK(ends_at>starts_at),
    active boolean NOT NULL DEFAULT true,
    UNIQUE(entity_type,entity_id,asset_id),
    FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);
CREATE INDEX asset_reservations_active_idx ON asset_reservations(organization_id,asset_id,starts_at,ends_at)
    WHERE active;

CREATE TABLE workflow_history (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    entity_type text NOT NULL,
    entity_id uuid NOT NULL,
    activity_id text NOT NULL UNIQUE,
    from_status text NOT NULL,
    to_status text NOT NULL,
    command_id uuid REFERENCES workflow_commands(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX workflow_history_entity_idx ON workflow_history(organization_id,entity_type,entity_id,
    created_at);

CREATE TABLE topology_versions (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL,
    author_id uuid NOT NULL REFERENCES users(id),
    version integer NOT NULL DEFAULT 1,
    status text NOT NULL DEFAULT 'draft' CHECK(status IN ('draft','published','superseded')),
    nodes jsonb NOT NULL DEFAULT '[]',
    edges jsonb NOT NULL DEFAULT '[]',
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE UNIQUE INDEX topology_one_published_idx ON topology_versions(organization_id,district_id) WHERE
    status='published';

CREATE TABLE switching_programs (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL,
    title text NOT NULL,
    author_id uuid NOT NULL REFERENCES users(id),
    version integer NOT NULL DEFAULT 1,
    steps jsonb NOT NULL,
    status text NOT NULL DEFAULT 'draft' CHECK(status IN ('draft','approved','pending','running','completed',
        'cancelled')),
    approved_version integer,
    approved_by uuid REFERENCES users(id),
    approved_at timestamptz,
    current_step integer NOT NULL DEFAULT 0,
    workflow_id text UNIQUE,
    pending_command uuid,
    scheduled_start timestamptz NOT NULL,
    scheduled_end timestamptz NOT NULL CHECK(scheduled_end>scheduled_start),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(organization_id,id),
    CHECK(approved_by IS NULL OR approved_by<>author_id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);

CREATE TABLE planned_outages (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL,
    title text NOT NULL,
    author_id uuid NOT NULL REFERENCES users(id),
    version integer NOT NULL DEFAULT 1,
    status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','scheduled','active','completed',
        'cancelled')),
    workflow_id text NOT NULL UNIQUE,
    pending_command uuid,
    scheduled_start timestamptz NOT NULL,
    scheduled_end timestamptz NOT NULL CHECK(scheduled_end>scheduled_start),
    asset_ids jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);

CREATE TABLE shifts (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL,
    outgoing_user_id uuid NOT NULL REFERENCES users(id),
    incoming_user_id uuid REFERENCES users(id),
    summary text NOT NULL,
    snapshot jsonb NOT NULL,
    status text NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','accepted')),
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    accepted_at timestamptz,
    CHECK(incoming_user_id IS NULL OR incoming_user_id<>outgoing_user_id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);

CREATE TABLE files (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid,
    owner_type text NOT NULL CHECK(owner_type IN ('workorder','asset','incident')),
    owner_id uuid NOT NULL,
    filename text NOT NULL,
    content_type text NOT NULL,
    size_bytes bigint NOT NULL CHECK(size_bytes>=0 AND size_bytes<=20971520),
    sha256 char(64),
    status text NOT NULL CHECK(status IN ('pending','ready','failed')),
    object_key text NOT NULL UNIQUE,
    created_by uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX files_owner_idx ON files(organization_id,owner_type,owner_id,status);
ALTER TABLE workorders ADD CONSTRAINT workorders_report_file_fk FOREIGN KEY(report_file_id) REFERENCES
    files(id);

CREATE TABLE telemetry_sources (
    organization_id uuid NOT NULL,
    district_id uuid NOT NULL,
    source_id text NOT NULL,
    epoch bigint NOT NULL DEFAULT 1 CHECK(epoch>=0),
    last_sequence bigint NOT NULL DEFAULT 0 CHECK(last_sequence>=0),
    enabled boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(organization_id,district_id,source_id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);

CREATE TABLE telemetry_history (
    event_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    district_id uuid NOT NULL,
    source_id text NOT NULL,
    asset_id uuid NOT NULL,
    epoch bigint NOT NULL CHECK(epoch>=0),
    sequence bigint NOT NULL CHECK(sequence>=0),
    measured_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL,
    value double precision NOT NULL,
    unit text NOT NULL,
    quality text NOT NULL CHECK(quality IN ('good','uncertain','bad','invalid')),
    PRIMARY KEY(event_id,received_at),
    FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
) PARTITION BY RANGE(received_at);
DO $body$
DECLARE day date;
BEGIN
 FOR day IN SELECT generate_series(current_date-7,current_date+7,'1 day')::date LOOP
  EXECUTE format('CREATE TABLE telemetry_history_%s PARTITION OF telemetry_history FOR VALUES FROM (%L) TO (%L)',
   to_char(day,'YYYYMMDD'),day::timestamptz,(day+1)::timestamptz);
 END LOOP;
END $body$;

CREATE TABLE telemetry_history_default PARTITION OF telemetry_history DEFAULT;
CREATE INDEX telemetry_history_asset_time_idx ON telemetry_history(organization_id,asset_id,received_at DESC);

CREATE TABLE telemetry_current (
    event_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    district_id uuid NOT NULL,
    source_id text NOT NULL,
    asset_id uuid NOT NULL,
    epoch bigint NOT NULL,
    sequence bigint NOT NULL,
    measured_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL,
    value double precision NOT NULL,
    unit text NOT NULL,
    quality text NOT NULL,
    PRIMARY KEY(asset_id,source_id),
    FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX telemetry_current_district_idx ON telemetry_current(organization_id,district_id);

CREATE TABLE telemetry_aggregates (
    organization_id uuid NOT NULL,
    asset_id uuid NOT NULL,
    source_id text NOT NULL,
    interval_kind text NOT NULL CHECK(interval_kind IN ('minute','hour')),
    bucket timestamptz NOT NULL,
    sample_count bigint NOT NULL,
    sum_value double precision NOT NULL,
    min_value double precision NOT NULL,
    max_value double precision NOT NULL,
    PRIMARY KEY(asset_id,source_id,interval_kind,bucket),
    FOREIGN KEY(organization_id,asset_id) REFERENCES assets(organization_id,id)
);

CREATE TABLE failed_messages (
    id uuid PRIMARY KEY,
    organization_id uuid REFERENCES organizations(id),
    district_id uuid,
    handler text NOT NULL,
    subject text NOT NULL,
    payload_base64 text NOT NULL,
    error_code text NOT NULL,
    deliveries integer NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    replayed_at timestamptz,
    replayed_by uuid REFERENCES users(id),
    FOREIGN KEY(organization_id,district_id) REFERENCES districts(organization_id,id)
);
CREATE INDEX failed_messages_org_idx ON failed_messages(organization_id,created_at DESC);

-- A disabled, non-member service identity makes automatic observations distinguishable

-- from human actions. It cannot authenticate or administer an organization.
INSERT INTO users(id,email,display_name,password_hash,must_change_password,enabled)
VALUES ('00000000-0000-4000-8000-000000000900','simulator@system.invalid','Симулятор электросети',
    '{disabled-system-identity}',false,false)
ON CONFLICT(id) DO NOTHING;

-- Reserve a verification flag on user identities. A mailbox that has never been

-- confirmed cannot be attached to another organization by an administrator.
ALTER TABLE users ADD COLUMN email_verified boolean NOT NULL DEFAULT false;


-- V2 runtime state is owned by PostgreSQL; nginx only calls the entry procedures.

CREATE TABLE settings (
    key text PRIMARY KEY,
    value text NOT NULL
);

CREATE TABLE sessions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    token_hash text NOT NULL UNIQUE,
    user_id uuid REFERENCES users(id),
    csrf text NOT NULL,
    return_to text,
    created_at timestamptz NOT NULL DEFAULT now(),
    last_access_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now()+interval '8 hours'
);
CREATE INDEX sessions_user_idx ON sessions(user_id);
CREATE INDEX sessions_expiry_idx ON sessions(expires_at);

CREATE TABLE login_attempts (
    email text NOT NULL,
    attempted_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX login_attempts_email_time ON login_attempts(email,attempted_at);

CREATE TABLE password_reset_codes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations,
    user_id uuid NOT NULL REFERENCES users,
    issued_by uuid NOT NULL REFERENCES users,
    code_hash text NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    used_at timestamptz
);

CREATE TABLE oidc_clients (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES organizations,
    client_id text NOT NULL UNIQUE,
    name text NOT NULL,
    type text NOT NULL CHECK(type IN ('public','machine')),
    secret_hash text,
    redirect_uris jsonb NOT NULL DEFAULT '[]',
    scopes jsonb NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    created_by uuid NOT NULL REFERENCES users,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE oauth_codes (
    code_hash text PRIMARY KEY,
    client_id uuid NOT NULL REFERENCES oidc_clients,
    user_id uuid NOT NULL REFERENCES users,
    redirect_uri text NOT NULL,
    challenge text NOT NULL,
    nonce text,
    scopes jsonb NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT now()+interval '2 minutes'
);

CREATE TABLE oauth_tokens (
    token_hash text PRIMARY KEY,
    client_id uuid NOT NULL REFERENCES oidc_clients,
    user_id uuid REFERENCES users,
    scopes jsonb NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT now()+interval '10 minutes'
);
CREATE INDEX oauth_tokens_client_idx ON oauth_tokens(client_id);

CREATE TABLE file_contents (
    file_id uuid PRIMARY KEY REFERENCES files ON DELETE CASCADE,
    ciphertext bytea NOT NULL
);

CREATE TABLE telemetry_receipts (
    event_id uuid PRIMARY KEY,
    payload jsonb NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE telemetry_aggregates DROP CONSTRAINT telemetry_aggregates_pkey;
ALTER TABLE telemetry_aggregates ADD COLUMN unit text NOT NULL DEFAULT '';
ALTER TABLE telemetry_aggregates ADD COLUMN quality_rank integer NOT NULL DEFAULT 0;
ALTER TABLE telemetry_aggregates ADD PRIMARY KEY(asset_id,source_id,interval_kind,bucket,unit);
ALTER TABLE outbox DROP CONSTRAINT outbox_destination_check;
ALTER TABLE outbox ADD CHECK(destination IN ('events','workflow','telemetry'));

CREATE TABLE runtime (
    id boolean PRIMARY KEY DEFAULT true CHECK(id),
    heartbeat timestamptz NOT NULL,
    maintained_at timestamptz NOT NULL,
    simulated_at timestamptz NOT NULL
);
INSERT INTO runtime VALUES (true,now(),'-infinity',now());
