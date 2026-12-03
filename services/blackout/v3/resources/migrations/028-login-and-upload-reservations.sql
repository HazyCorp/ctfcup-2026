ALTER TABLE login_attempts ADD COLUMN client_addr inet;
ALTER TABLE files ADD COLUMN upload_attempt uuid;
