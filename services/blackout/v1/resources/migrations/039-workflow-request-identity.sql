-- Commands already in flight retain their durable internal activity IDs.
ALTER TABLE workflow_commands ADD COLUMN request_id uuid;
CREATE UNIQUE INDEX workflow_commands_client_request
  ON workflow_commands(organization_id,actor_id,(coalesce(request_id,id)));
