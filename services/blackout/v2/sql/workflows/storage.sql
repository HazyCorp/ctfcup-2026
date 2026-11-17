-- Private, prepared table variants avoid repeated EXECUTE parsing/planning.
CREATE OR REPLACE FUNCTION workflow_read(kind text, id uuid, organization_id uuid) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_workflow_read' LANGUAGE C STRICT;

CREATE OR REPLACE FUNCTION workflow_pending(kind text, id uuid, command_id uuid) RETURNS jsonb
AS '$libdir/blackout_crypto', 'blackout_workflow_pending' LANGUAGE C STRICT;

CREATE OR REPLACE FUNCTION workflow_state(kind text, id uuid, state text) RETURNS void
AS '$libdir/blackout_crypto', 'blackout_workflow_state' LANGUAGE C STRICT;
