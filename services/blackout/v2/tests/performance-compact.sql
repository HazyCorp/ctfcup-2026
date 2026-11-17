\set ON_ERROR_STOP on
BEGIN;
SET LOCAL search_path=portal,public;
DO $$
DECLARE
    selected record;
    membership jsonb;
    full_response jsonb;
    compact_response jsonb;
    request jsonb;
BEGIN
    SELECT p.id,p.organization_id,m.user_id INTO STRICT selected
    FROM restoration_plans p JOIN memberships m ON m.organization_id=p.organization_id
    JOIN users u ON u.id=m.user_id
    WHERE m.enabled AND m.all_districts AND u.enabled ORDER BY p.id DESC LIMIT 1;
    membership=member(selected.user_id,selected.organization_id);
    request=jsonb_build_object('method','GET','path','/api/restoration/plans/'||selected.id);
    CALL restoration_request(membership,request,full_response);
    CALL restoration_request(membership,request||'{"query":{"view":"compact"}}',compact_response);
    IF NOT (full_response->'body' ? 'updates') OR compact_response->'body' ? 'updates' OR
        compact_response IS DISTINCT FROM jsonb_set(full_response,'{body}',(full_response->'body')-'updates') THEN
        RAISE EXCEPTION 'Compact read must preserve every non-history field';
    END IF;
END $$;
ROLLBACK;
