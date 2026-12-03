-- SAS looks up tokens by equality (including an OR over all seven token fields
-- for revocation/introspection). Hash indexes also accept arbitrarily large JWTs.
CREATE INDEX oauth2_client_id_idx ON oauth2_registered_client (client_id);
CREATE INDEX oauth2_authorization_client_idx ON oauth2_authorization (registered_client_id);
CREATE INDEX oauth2_authorization_principal_idx ON oauth2_authorization (principal_name);
CREATE INDEX oauth2_authorization_state_idx ON oauth2_authorization USING hash (state) WHERE state IS NOT NULL;
CREATE INDEX oauth2_authorization_code_idx ON oauth2_authorization USING hash (authorization_code_value) WHERE authorization_code_value IS NOT NULL;
CREATE INDEX oauth2_authorization_access_idx ON oauth2_authorization USING hash (access_token_value) WHERE access_token_value IS NOT NULL;
CREATE INDEX oauth2_authorization_id_token_idx ON oauth2_authorization USING hash (oidc_id_token_value) WHERE oidc_id_token_value IS NOT NULL;
CREATE INDEX oauth2_authorization_refresh_idx ON oauth2_authorization USING hash (refresh_token_value) WHERE refresh_token_value IS NOT NULL;
CREATE INDEX oauth2_authorization_user_code_idx ON oauth2_authorization USING hash (user_code_value) WHERE user_code_value IS NOT NULL;
CREATE INDEX oauth2_authorization_device_idx ON oauth2_authorization USING hash (device_code_value) WHERE device_code_value IS NOT NULL;
