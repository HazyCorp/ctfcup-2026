-- SAS uses SQL type metadata to bind text on PostgreSQL. Session attributes remain bytea.
ALTER TABLE oauth2_authorization ALTER COLUMN attributes TYPE text USING convert_from(attributes, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN authorization_code_value TYPE text USING convert_from(authorization_code_value, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN authorization_code_metadata TYPE text USING convert_from(authorization_code_metadata, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN access_token_value TYPE text USING convert_from(access_token_value, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN access_token_metadata TYPE text USING convert_from(access_token_metadata, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN oidc_id_token_value TYPE text USING convert_from(oidc_id_token_value, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN oidc_id_token_metadata TYPE text USING convert_from(oidc_id_token_metadata, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN refresh_token_value TYPE text USING convert_from(refresh_token_value, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN refresh_token_metadata TYPE text USING convert_from(refresh_token_metadata, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN user_code_value TYPE text USING convert_from(user_code_value, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN user_code_metadata TYPE text USING convert_from(user_code_metadata, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN device_code_value TYPE text USING convert_from(device_code_value, 'UTF8');
ALTER TABLE oauth2_authorization ALTER COLUMN device_code_metadata TYPE text USING convert_from(device_code_metadata, 'UTF8');
