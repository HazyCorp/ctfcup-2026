SET search_path = portal, public;

-- Existing identifiers and references stay intact. Only future inserts use the
-- new index-local IDs, including tables created by the older schema files.
DO $$
DECLARE
    column_default record;
BEGIN
    FOR column_default IN
        SELECT c.relname,a.attname
        FROM pg_attrdef d JOIN pg_attribute a ON a.attrelid=d.adrelid AND a.attnum=d.adnum
        JOIN pg_class c ON c.oid=d.adrelid JOIN pg_namespace n ON n.oid=c.relnamespace
        WHERE n.nspname='portal' AND pg_get_expr(d.adbin,d.adrelid)='gen_random_uuid()'
    LOOP
        EXECUTE format('ALTER TABLE portal.%I ALTER COLUMN %I SET DEFAULT portal.uuid7()',
            column_default.relname,column_default.attname);
    END LOOP;
END $$;
