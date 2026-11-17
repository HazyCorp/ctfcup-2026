CREATE OR REPLACE FUNCTION me(uid uuid) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
BEGIN
    RETURN (
    SELECT jsonb_build_object('user',(SELECT jsonb_build_object('id',id,'email',email,'display_name',
        display_name,'must_change_password',must_change_password) FROM users WHERE id=uid AND enabled),
    'organizations',(SELECT coalesce(jsonb_agg(row ORDER BY row->>'name'),'[]') FROM (
    SELECT jsonb_build_object('id',o.id,'name',o.name,'all_districts',m.all_districts,
    'roles',(SELECT coalesce(jsonb_agg(role ORDER BY role),'[]') FROM membership_roles WHERE user_id=uid AND
        organization_id=o.id),
    'district_ids',(SELECT coalesce(jsonb_agg(district_id ORDER BY district_id),'[]') FROM
        membership_districts WHERE user_id=uid AND organization_id=o.id)) row
    FROM organizations o JOIN memberships m ON m.organization_id=o.id WHERE m.user_id=uid AND m.enabled) q)));
END $$;
