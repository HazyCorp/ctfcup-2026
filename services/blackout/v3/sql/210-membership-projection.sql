SET search_path = portal, public;

-- Transactional projection of normalized grants, not a timed authorization cache.
-- Triggers keep direct SQL grant/revoke operations immediately visible as well.
ALTER TABLE memberships ADD COLUMN IF NOT EXISTS roles text[] NOT NULL DEFAULT '{}';
ALTER TABLE memberships ADD COLUMN IF NOT EXISTS district_ids uuid[] NOT NULL DEFAULT '{}';

CREATE OR REPLACE FUNCTION project_membership_grant() RETURNS trigger LANGUAGE plpgsql SET search_path=pg_catalog,portal,pg_temp AS $$
BEGIN
    IF TG_OP<>'INSERT' THEN
        IF TG_TABLE_NAME='membership_roles' THEN
            UPDATE portal.memberships SET roles=array_remove(roles,OLD.role)
                WHERE user_id=OLD.user_id AND organization_id=OLD.organization_id;
        ELSE
            UPDATE portal.memberships SET district_ids=array_remove(district_ids,OLD.district_id)
                WHERE user_id=OLD.user_id AND organization_id=OLD.organization_id;
        END IF;
    END IF;

    IF TG_OP<>'DELETE' THEN
        -- Update the locked row's current array, rather than an earlier aggregate
        -- snapshot: concurrent independent grants must not overwrite each other.
        IF TG_TABLE_NAME='membership_roles' THEN
            UPDATE portal.memberships SET roles=array_append(roles,NEW.role)
                WHERE user_id=NEW.user_id AND organization_id=NEW.organization_id;
        ELSE
            UPDATE portal.memberships SET district_ids=array_append(district_ids,NEW.district_id)
                WHERE user_id=NEW.user_id AND organization_id=NEW.organization_id;
        END IF;
    END IF;
    RETURN NULL;
END $$;

CREATE OR REPLACE TRIGGER membership_roles_projection
    AFTER INSERT OR UPDATE OR DELETE ON membership_roles
    FOR EACH ROW EXECUTE FUNCTION project_membership_grant();
CREATE OR REPLACE TRIGGER membership_districts_projection
    AFTER INSERT OR UPDATE OR DELETE ON membership_districts
    FOR EACH ROW EXECUTE FUNCTION project_membership_grant();

-- Backfill once; normal deploys must not rewrite every member or race grant changes.
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM schema_migrations WHERE name='210-membership-projection.sql') THEN
        LOCK TABLE membership_roles,membership_districts IN SHARE MODE;
        UPDATE memberships m SET
            roles=ARRAY(SELECT role FROM membership_roles r
                WHERE r.user_id=m.user_id AND r.organization_id=m.organization_id ORDER BY role),
            district_ids=ARRAY(SELECT district_id FROM membership_districts d
                WHERE d.user_id=m.user_id AND d.organization_id=m.organization_id ORDER BY district_id);
        INSERT INTO schema_migrations(name) VALUES('210-membership-projection.sql');
    END IF;
END $$;

REVOKE ALL ON FUNCTION project_membership_grant() FROM PUBLIC,blackout_api,blackout_jobs;
