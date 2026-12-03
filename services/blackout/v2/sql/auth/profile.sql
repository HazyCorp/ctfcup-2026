CREATE OR REPLACE FUNCTION me(uid uuid) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN (
    SELECT jsonb_build_object('user',(SELECT jsonb_build_object('id',id,'email',email,'display_name',
        display_name,'must_change_password',must_change_password) FROM users WHERE id=uid AND enabled),
    'organizations',(SELECT coalesce(jsonb_agg(row ORDER BY row->>'name'),'[]') FROM (
    SELECT jsonb_build_object('id',o.id,'name',o.name,'all_districts',m.all_districts,
    'roles',ARRAY(SELECT role FROM unnest(m.roles) role ORDER BY role),
    'district_ids',ARRAY(SELECT id FROM unnest(m.district_ids) id ORDER BY id)) row
    FROM organizations o JOIN memberships m ON m.organization_id=o.id WHERE m.user_id=uid AND m.enabled) q)));
END $$;
