SET search_path = portal, public;

-- All restoration mutations serialize per organization before acquiring row locks.

-- Balances and reservations are updated in the same transaction as domain events.

CREATE TABLE restoration_crews (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL REFERENCES districts(id),
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 160),
    leader_id uuid NOT NULL REFERENCES users(id),
    skills text[] NOT NULL DEFAULT '{}',
    headcount integer NOT NULL CHECK (headcount BETWEEN 1 AND 100),
    available_from timestamptz NOT NULL,
    available_until timestamptz NOT NULL,
    status text NOT NULL DEFAULT 'ready' CHECK (status IN ('ready','unavailable','retired')),
    notes text NOT NULL DEFAULT '',
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (available_until > available_from),
    UNIQUE (organization_id,district_id,name)
);
CREATE INDEX restoration_crews_district ON restoration_crews(organization_id,district_id,status);

CREATE TABLE restoration_vehicles (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL REFERENCES districts(id),
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 160),
    registration text NOT NULL CHECK (length(registration) BETWEEN 1 AND 40),
    kind text NOT NULL CHECK (kind IN ('transport','crane','generator','laboratory','excavator')),
    capacity numeric(12,3) NOT NULL DEFAULT 0 CHECK (capacity >= 0),
    status text NOT NULL DEFAULT 'ready' CHECK (status IN ('ready','maintenance','retired')),
    inspection_due date NOT NULL,
    notes text NOT NULL DEFAULT '',
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id,registration)
);

CREATE TABLE restoration_materials (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL REFERENCES districts(id),
    sku text NOT NULL CHECK (length(sku) BETWEEN 1 AND 60),
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 160),
    unit text NOT NULL CHECK (unit IN ('piece','meter','kg','liter','set')),
    minimum_stock numeric(14,3) NOT NULL DEFAULT 0 CHECK (minimum_stock >= 0),
    unit_cost numeric(14,2) NOT NULL DEFAULT 0 CHECK (unit_cost >= 0),
    active boolean NOT NULL DEFAULT true,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id,district_id,sku)
);

CREATE TABLE restoration_warehouses (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL REFERENCES districts(id),
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 160),
    address text NOT NULL DEFAULT '',
    keeper_id uuid NOT NULL REFERENCES users(id),
    active boolean NOT NULL DEFAULT true,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id,district_id,name)
);

CREATE TABLE restoration_stock (
    warehouse_id uuid NOT NULL REFERENCES restoration_warehouses(id),
    material_id uuid NOT NULL REFERENCES restoration_materials(id),
    on_hand numeric(14,3) NOT NULL DEFAULT 0 CHECK (on_hand >= 0),
    reserved numeric(14,3) NOT NULL DEFAULT 0 CHECK (reserved >= 0 AND reserved <= on_hand),
    version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (warehouse_id,material_id)
);

CREATE TABLE restoration_plans (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL REFERENCES districts(id),
    title text NOT NULL CHECK (length(title) BETWEEN 1 AND 200),
    objective text NOT NULL DEFAULT '',
    incident_id uuid REFERENCES incidents(id),
    priority text NOT NULL DEFAULT 'normal' CHECK (priority IN ('low','normal','high','critical')),
    status text NOT NULL DEFAULT 'draft'
        CHECK (status IN ('draft','submitted','approved','active','completed','cancelled')),
    coordinator_id uuid NOT NULL REFERENCES users(id),
    author_id uuid NOT NULL REFERENCES users(id),
    approver_id uuid REFERENCES users(id),
    submitted_by uuid REFERENCES users(id),
    starts_at timestamptz NOT NULL,
    deadline timestamptz NOT NULL,
    budget numeric(14,2) NOT NULL DEFAULT 0 CHECK (budget >= 0),
    revision integer NOT NULL DEFAULT 1,
    version integer NOT NULL DEFAULT 1,
    approved_revision integer,
    submitted_at timestamptz,
    approved_at timestamptz,
    started_at timestamptz,
    completed_at timestamptz,
    closure_report text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (deadline > starts_at)
);
CREATE INDEX restoration_plans_board ON restoration_plans(organization_id,district_id,status,deadline);

CREATE TABLE restoration_tasks (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    plan_id uuid NOT NULL REFERENCES restoration_plans(id),
    title text NOT NULL CHECK (length(title) BETWEEN 1 AND 200),
    instructions text NOT NULL DEFAULT '',
    sequence integer NOT NULL CHECK (sequence BETWEEN 1 AND 10000),
    asset_id uuid REFERENCES assets(id),
    crew_id uuid REFERENCES restoration_crews(id),
    vehicle_id uuid REFERENCES restoration_vehicles(id),
    required_skills text[] NOT NULL DEFAULT '{}',
    duration_minutes integer NOT NULL CHECK (duration_minutes BETWEEN 1 AND 10080),
    planned_start timestamptz NOT NULL,
    planned_end timestamptz NOT NULL,
    status text NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending','running','blocked','review','completed','cancelled')),
    progress integer NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    safety_checklist jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(safety_checklist)='array'),
    safety_confirmed jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(safety_confirmed)='array'),
    block_reason text NOT NULL DEFAULT '',
    completion_report text NOT NULL DEFAULT '',
    material_usage jsonb NOT NULL DEFAULT '[]',
    reported_by uuid REFERENCES users(id),
    started_at timestamptz,
    finished_at timestamptz,
    accepted_by uuid REFERENCES users(id),
    accepted_at timestamptz,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (planned_end > planned_start),
    UNIQUE (plan_id,sequence)
);
CREATE INDEX restoration_tasks_plan ON restoration_tasks(plan_id,status);
CREATE INDEX restoration_tasks_crew ON restoration_tasks(crew_id,planned_start,planned_end);
CREATE INDEX restoration_tasks_vehicle ON restoration_tasks(vehicle_id,planned_start,planned_end);

CREATE TABLE restoration_dependencies (
    task_id uuid NOT NULL REFERENCES restoration_tasks(id) ON DELETE CASCADE,
    predecessor_id uuid NOT NULL REFERENCES restoration_tasks(id) ON DELETE CASCADE,
    PRIMARY KEY (task_id,predecessor_id),
    CHECK (task_id <> predecessor_id)
);

CREATE TABLE restoration_requirements (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    task_id uuid NOT NULL REFERENCES restoration_tasks(id) ON DELETE CASCADE,
    warehouse_id uuid NOT NULL REFERENCES restoration_warehouses(id),
    material_id uuid NOT NULL REFERENCES restoration_materials(id),
    quantity numeric(14,3) NOT NULL CHECK (quantity > 0),
    reserved numeric(14,3) NOT NULL DEFAULT 0 CHECK (reserved >= 0 AND reserved <= quantity),
    consumed numeric(14,3) NOT NULL DEFAULT 0 CHECK (consumed >= 0 AND consumed <= quantity),
    unit_cost numeric(14,2) NOT NULL DEFAULT 0,
    UNIQUE (task_id,warehouse_id,material_id),
    CHECK (reserved+consumed <= quantity)
);

CREATE TABLE restoration_ledger (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL REFERENCES districts(id),
    warehouse_id uuid NOT NULL REFERENCES restoration_warehouses(id),
    material_id uuid NOT NULL REFERENCES restoration_materials(id),
    plan_id uuid REFERENCES restoration_plans(id),
    task_id uuid REFERENCES restoration_tasks(id),
    kind text NOT NULL CHECK (kind IN ('receipt','writeoff','transfer_out','transfer_in','reserve','release',
        'consume')),
    quantity numeric(14,3) NOT NULL CHECK (quantity > 0),
    on_hand_delta numeric(14,3) NOT NULL,
    reserved_delta numeric(14,3) NOT NULL,
    balance_after numeric(14,3) NOT NULL,
    reserved_after numeric(14,3) NOT NULL,
    actor_id uuid NOT NULL REFERENCES users(id),
    reference text NOT NULL DEFAULT '',
    operation_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX restoration_ledger_stock ON restoration_ledger(warehouse_id,material_id,created_at DESC,id);
CREATE INDEX restoration_ledger_plan ON restoration_ledger(plan_id,created_at,id);

CREATE TABLE restoration_updates (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    plan_id uuid NOT NULL REFERENCES restoration_plans(id),
    task_id uuid REFERENCES restoration_tasks(id) ON DELETE SET NULL,
    actor_id uuid NOT NULL REFERENCES users(id),
    kind text NOT NULL,
    message text NOT NULL,
    details jsonb NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX restoration_updates_plan ON restoration_updates(plan_id,created_at DESC,id);

CREATE TABLE restoration_approvals (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    plan_id uuid NOT NULL REFERENCES restoration_plans(id),
    revision integer NOT NULL,
    actor_id uuid NOT NULL REFERENCES users(id),
    decision text NOT NULL CHECK (decision IN ('submitted','approved','rejected','reopened')),
    comment text NOT NULL DEFAULT '',
    snapshot jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- The command journal is keyed by actor as well as organization: one user's

-- idempotency key can never reveal another user's response or steal an operation.

CREATE TABLE restoration_commands (
    organization_id uuid NOT NULL REFERENCES organizations(id),
    actor_id uuid NOT NULL REFERENCES users(id),
    command_id uuid NOT NULL,
    request_hash text NOT NULL,
    response jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id,actor_id,command_id)
);
CREATE INDEX restoration_commands_age ON restoration_commands(created_at);

CREATE TABLE restoration_templates (
    id uuid PRIMARY KEY DEFAULT portal.uuid7(),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    district_id uuid NOT NULL REFERENCES districts(id),
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 160),
    description text NOT NULL DEFAULT '',
    tasks jsonb NOT NULL CHECK (jsonb_typeof(tasks)='array'),
    author_id uuid NOT NULL REFERENCES users(id),
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id,district_id,name)
);
