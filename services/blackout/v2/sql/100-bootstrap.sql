SET search_path=portal,public;

-- Read the deployment secrets staged for PostgreSQL by its entrypoint. The
-- migration container only needs its administrative database credential.
INSERT INTO settings VALUES('metrics_token',pg_read_file('/run/blackout-admin/metrics-token'));

CREATE ROLE blackout_api LOGIN;
CREATE ROLE blackout_jobs LOGIN;
DO $$ BEGIN
    EXECUTE format('ALTER ROLE blackout_api PASSWORD %L',pg_read_file('/run/blackout-admin/api-password'));
    EXECUTE format('ALTER ROLE blackout_jobs PASSWORD %L',pg_read_file('/run/blackout-admin/jobs-password'));
END $$;
-- Install the API error log filter before parsing the first Bind parameters.
ALTER ROLE blackout_api SET session_preload_libraries = 'blackout_crypto';

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON SCHEMA portal FROM PUBLIC;
REVOKE ALL ON ALL TABLES IN SCHEMA portal FROM PUBLIC;
REVOKE ALL ON ALL ROUTINES IN SCHEMA portal FROM PUBLIC;
ALTER DEFAULT PRIVILEGES REVOKE EXECUTE ON ROUTINES FROM PUBLIC;

GRANT USAGE ON SCHEMA portal TO blackout_api,blackout_jobs;
GRANT EXECUTE ON PROCEDURE portal.http(jsonb) TO blackout_api;
GRANT EXECUTE ON PROCEDURE portal.tick() TO blackout_jobs;

-- Demo data uses a generated password and requires changing it on first login.
INSERT INTO users(id,email,display_name,password_hash,must_change_password,email_verified)
VALUES('00000000-0000-4000-8000-000000000001','admin@demo.local','Администратор',
    portal.password_hash(pg_read_file('/run/blackout-admin/demo-password')),true,true);

INSERT INTO organizations(id,name) VALUES('00000000-0000-4000-8000-000000000002',
    'Северные электрические сети');

INSERT INTO districts(id,organization_id,name) VALUES('00000000-0000-4000-8000-000000000003',
    '00000000-0000-4000-8000-000000000002','Центральный район');

INSERT INTO memberships(user_id,organization_id,all_districts) VALUES('00000000-0000-4000-8000-000000000001',
    '00000000-0000-4000-8000-000000000002',true);

INSERT INTO membership_roles SELECT '00000000-0000-4000-8000-000000000001'::uuid,
    '00000000-0000-4000-8000-000000000002'::uuid,r FROM unnest(ARRAY['org_admin','engineer','dispatcher']) r;

INSERT INTO assets(id,organization_id,district_id,designation,type) VALUES
 ('00000000-0000-4000-8000-000000000101','00000000-0000-4000-8000-000000000002',
     '00000000-0000-4000-8000-000000000003','ПС Северная','substation'),
 ('00000000-0000-4000-8000-000000000102','00000000-0000-4000-8000-000000000002',
     '00000000-0000-4000-8000-000000000003','QF-101','switch'),
 ('00000000-0000-4000-8000-000000000103','00000000-0000-4000-8000-000000000002',
     '00000000-0000-4000-8000-000000000003','Т-1','transformer'),
 ('00000000-0000-4000-8000-000000000104','00000000-0000-4000-8000-000000000002',
     '00000000-0000-4000-8000-000000000003','Фидер 10 кВ','line'),
 ('00000000-0000-4000-8000-000000000105','00000000-0000-4000-8000-000000000002',
     '00000000-0000-4000-8000-000000000003','Жилой квартал','consumer');

INSERT INTO telemetry_sources(organization_id,district_id,source_id)
    VALUES('00000000-0000-4000-8000-000000000002','00000000-0000-4000-8000-000000000003','simulator');

INSERT INTO topology_versions(id,organization_id,district_id,author_id,status,nodes,edges,published_at)
SELECT '00000000-0000-4000-8000-000000000110','00000000-0000-4000-8000-000000000002',
    '00000000-0000-4000-8000-000000000003','00000000-0000-4000-8000-000000000001','published',
 (SELECT jsonb_agg(jsonb_build_object('id',id,'x',(right(id::text,3)::int-101)*250,'y',100) ORDER BY id) FROM
     assets),
 (SELECT jsonb_agg(jsonb_build_object('id',n::text,'source','00000000-0000-4000-8000-'||lpad(n::text,12,'0'),
     'target','00000000-0000-4000-8000-'||lpad((n+1)::text,12,'0'))) FROM generate_series(101,104) n),now();

UPDATE assets SET parameters='{"nominal_voltage_kv":10}' WHERE
    organization_id='00000000-0000-4000-8000-000000000002';

INSERT INTO incidents(id,organization_id,district_id,asset_id,title,description,priority,author_id,
    affected_consumers)
VALUES('00000000-0000-4000-8000-000000000120','00000000-0000-4000-8000-000000000002',
    '00000000-0000-4000-8000-000000000003','00000000-0000-4000-8000-000000000104',
 'Отклонение напряжения на фидере',
     'Демонстрационная авария. Требуется оценка оборудования и назначение работ.','high',
     '00000000-0000-4000-8000-000000000001',120);

INSERT INTO bootstrap_state(phase) VALUES('v2-ready');
