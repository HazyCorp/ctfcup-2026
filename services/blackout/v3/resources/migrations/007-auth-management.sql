CREATE TABLE portal_oidc_clients (
  id uuid PRIMARY KEY,
  organization_id uuid NOT NULL REFERENCES organizations(id),
  registered_client_id varchar(100) NOT NULL UNIQUE REFERENCES oauth2_registered_client(id),
  client_type text NOT NULL CHECK (client_type IN ('public','machine')),
  created_by uuid NOT NULL REFERENCES users(id),
  enabled boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX portal_oidc_clients_organization ON portal_oidc_clients(organization_id,created_at);
CREATE TABLE password_reset_codes (
  id uuid PRIMARY KEY,
  organization_id uuid NOT NULL REFERENCES organizations(id),
  user_id uuid NOT NULL REFERENCES users(id),
  code_hash text NOT NULL UNIQUE,
  expires_at timestamptz NOT NULL,
  used_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX password_reset_codes_user ON password_reset_codes(user_id,expires_at);
