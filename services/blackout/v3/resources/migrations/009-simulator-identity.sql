-- A disabled, non-member service identity makes automatic observations distinguishable
-- from human actions. It cannot authenticate or administer an organization.
INSERT INTO users(id,email,display_name,password_hash,must_change_password,enabled)
VALUES ('00000000-0000-4000-8000-000000000900','simulator@system.invalid','Симулятор электросети','{disabled-system-identity}',false,false)
ON CONFLICT(id) DO NOTHING;
