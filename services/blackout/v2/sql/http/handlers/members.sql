CREATE OR REPLACE PROCEDURE gateway_members(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    path text=req->>'path';
    method text=req->>'method';
    b jsonb=coalesce(req->'body','{}');
    r jsonb;
    target uuid;

BEGIN
    IF path='/api/members' AND method='GET' THEN
        r=members_list(m);

    ELSIF path='/api/members' AND method='POST' THEN
        SELECT id INTO target FROM users WHERE email=lower(trim(b->>'email')) AND enabled AND
            email_verified;

        CALL grant_membership(m,target,b,true,r);

    ELSIF path<>'/api/members' AND method='PUT' THEN
        CALL grant_membership(m,split_part(path,'/',4)::uuid,b,false,r);

    ELSE
        PERFORM fail(405,'method_not_allowed');
    END IF;

    result=response(r,CASE method WHEN 'POST' THEN 201 ELSE 200 END);
    RETURN;
END $$;
