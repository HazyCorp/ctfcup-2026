-- Old commands have a known submission time but no recorded authority check.
ALTER TABLE workflow_commands ADD COLUMN authorization_checked_at timestamptz;

-- All three submission paths already lock their document before inserting.
-- Pin the user and current grant in the same order as a membership change.
CREATE FUNCTION portal_authorize_command() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
    grant_row memberships;
    did uuid;
    assignee uuid;
BEGIN
    PERFORM 1 FROM users WHERE id=NEW.actor_id AND enabled FOR SHARE;
    IF NOT FOUND THEN
        PERFORM portal_domain_fail(403,'forbidden','Нет доступа к организации');
    END IF;
    SELECT * INTO grant_row FROM memberships
      WHERE user_id=NEW.actor_id AND organization_id=NEW.organization_id AND enabled FOR SHARE;
    IF NOT FOUND THEN
        PERFORM portal_domain_fail(403,'forbidden','Нет доступа к организации');
    END IF;
    CASE NEW.entity_type
        WHEN 'workorder' THEN
            SELECT district_id,assignee_id INTO did,assignee FROM workorders
              WHERE id=NEW.entity_id AND organization_id=NEW.organization_id;
        WHEN 'switching' THEN
            SELECT district_id INTO did FROM switching_programs
              WHERE id=NEW.entity_id AND organization_id=NEW.organization_id;
        WHEN 'planned_outage' THEN
            SELECT district_id INTO did FROM planned_outages
              WHERE id=NEW.entity_id AND organization_id=NEW.organization_id;
    END CASE;
    IF did IS NULL OR NOT (grant_row.all_districts OR did=ANY(grant_row.district_ids)) THEN
        PERFORM portal_domain_fail(404,'not-found','Объект не найден');
    END IF;
    IF NEW.entity_type='workorder' AND NEW.action IN ('accept','report') THEN
        IF NOT 'crew_lead'=ANY(grant_row.roles) OR assignee IS DISTINCT FROM NEW.actor_id THEN
            PERFORM portal_domain_fail(403,'forbidden','Действие доступно назначенному руководителю бригады');
        END IF;
    ELSIF NOT grant_row.roles && ARRAY['dispatcher','senior_dispatcher']::text[] THEN
        PERFORM portal_domain_fail(403,'forbidden','Недостаточно прав для операции');
    END IF;
    NEW.authorization_checked_at=clock_timestamp();
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION portal_authorize_command() FROM PUBLIC;
CREATE TRIGGER record_command_authorization BEFORE INSERT ON workflow_commands
    FOR EACH ROW EXECUTE FUNCTION portal_authorize_command();

-- The SQL workorder producer and both worker implementations share this log.
CREATE FUNCTION portal_record_command_times() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
    authorized timestamptz;
    applied timestamptz;
BEGIN
    SELECT c.authorization_checked_at,c.applied_at INTO STRICT authorized,applied
      FROM workflow_commands c WHERE c.id=(NEW.details->>'command_id')::uuid
        AND c.organization_id=NEW.organization_id AND c.entity_type=NEW.entity_type
        AND c.entity_id=NEW.entity_id AND c.actor_id=NEW.actor_id;
    NEW.details=NEW.details||jsonb_build_object('authorization_checked_at',authorized);
    IF NEW.action<>'command_requested' THEN
        NEW.details=NEW.details||jsonb_build_object('applied_at',applied);
    END IF;
    NEW.created_at=clock_timestamp();
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION portal_record_command_times() FROM PUBLIC;
CREATE TRIGGER record_command_times BEFORE INSERT ON audit
    FOR EACH ROW WHEN (NEW.entity_type IN ('workorder','switching','planned_outage')
                        AND NEW.details->>'command_id' IS NOT NULL)
    EXECUTE FUNCTION portal_record_command_times();
