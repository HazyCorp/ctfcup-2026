CREATE OR REPLACE FUNCTION restoration_leader_name(ms memberships, u users, did uuid)
RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE WHEN u.enabled AND ms.enabled AND 'crew_lead'=ANY(ms.roles)
        AND (ms.all_districts OR did=ANY(ms.district_ids)) THEN u.display_name END
$$;

CREATE OR REPLACE FUNCTION restoration_locked_leader_name(oid uuid, did uuid, uid uuid)
RETURNS text LANGUAGE sql VOLATILE AS $$
    -- Lock even an ineligible member: reinstatement and replacement must serialize.
    SELECT restoration_leader_name(ms,u,did)
    FROM users u JOIN memberships ms ON ms.user_id=u.id
    WHERE u.id=uid AND ms.organization_id=oid FOR SHARE OF u,ms
$$;
