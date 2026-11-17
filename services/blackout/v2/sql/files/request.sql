CREATE OR REPLACE PROCEDURE files_request(m jsonb, req jsonb, INOUT result jsonb) LANGUAGE plpgsql AS $$
DECLARE
    q jsonb=req->'query';
    oid uuid=(m->>'organization_id')::uuid;
    r jsonb;
    f files;
    data bytea;
    name text;
    key text;
    eid uuid;
    kind text;
    used bigint;
    file_count bigint;
    upload_id uuid;
    file_hash text;

BEGIN
    IF req->>'path'='/api/files' THEN
        kind=q->>'owner_type';
        eid=(q->>'owner_id')::uuid;
        r=file_owner(m,kind,eid,req->>'method'='POST');

        IF req->>'method'='GET' THEN
            SELECT response(jsonb_build_object('items',coalesce(jsonb_agg(row),'[]'))) INTO result FROM
                (SELECT to_jsonb(t)-'object_key' row FROM files t WHERE organization_id=oid AND
                owner_type=kind AND owner_id=eid ORDER BY created_at DESC LIMIT 100) s;

        ELSIF req->>'method'='POST' THEN
            data=decode(coalesce(req->>'file_base64',''),'base64');

            IF octet_length(data)>20971520 THEN
                PERFORM fail(413,'file_too_large');
            END IF;

            name=url_decode(coalesce(req#>>'{headers,x-file-name}','attachment'));

            IF length(name) NOT BETWEEN 1 AND 200 OR name ~ '[[:cntrl:]/\\]' THEN
                PERFORM fail(400,'invalid_filename');
            END IF;

            upload_id=coalesce((req#>>'{headers,x-upload-id}')::uuid,portal.uuid7());
            file_hash=encode(digest(data,'sha256'),'hex');
            PERFORM pg_advisory_xact_lock(hashtextextended(upload_id::text,2));

            SELECT * INTO f FROM files WHERE id=upload_id FOR UPDATE;

            IF FOUND THEN
                IF f.organization_id<>oid OR f.created_by<>(m->>'user_id')::uuid OR f.owner_type<>kind OR
                    f.owner_id<>eid OR f.filename<>name OR f.sha256<>file_hash THEN
                    PERFORM fail(409,'upload_conflict');
                END IF;

                result=response(to_jsonb(f)-'object_key');
                RETURN;
            END IF;

            PERFORM 1 FROM organizations WHERE id=oid FOR NO KEY UPDATE;
            SELECT coalesce(sum(size_bytes) FILTER (WHERE status='ready'),0), count(*)
                INTO used,file_count FROM files WHERE organization_id=oid;

            IF used+octet_length(data)>524288000 OR file_count>=10000 THEN
                PERFORM fail(413,'org_quota_exceeded');
            END IF;

            INSERT INTO files(id,organization_id,district_id,owner_type,owner_id,filename,content_type,
                size_bytes,sha256,status,object_key,created_by)
            VALUES(upload_id,oid,(r->>'district_id')::uuid,kind,eid,name,
                left(coalesce(req#>>'{headers,content-type}','application/octet-stream'),200),
                octet_length(data),file_hash,'ready',token(),(m->>'user_id')::uuid) RETURNING * INTO f;

            SELECT value INTO key FROM settings WHERE settings.key='file_key';
            -- The file key is a random 256-bit secret; salted S2K needs no
            -- password stretching. Existing iterated-S2K ciphertext still decrypts.
            INSERT INTO file_contents VALUES(f.id,pgp_sym_encrypt_bytea(data,key,
                'cipher-algo=aes256,compress-algo=0,s2k-mode=1'));

            CALL audit_event(m,f.district_id,'file',f.id,'created',jsonb_build_object('owner_id',eid,
                'size_bytes',f.size_bytes));

            result=response(to_jsonb(f)-'object_key',201);

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

    ELSE
        IF req->>'method'<>'GET' THEN
            PERFORM fail(405,'method_not_allowed');
        END IF;

        SELECT * INTO f FROM files WHERE id=split_part(req->>'path','/',4)::uuid AND organization_id=oid AND
            status='ready';

        IF NOT FOUND THEN
            PERFORM fail(404,'not_found');
        END IF;

        PERFORM file_owner(m,f.owner_type,f.owner_id,false);
        SELECT value INTO key FROM settings WHERE settings.key='file_key';
        SELECT pgp_sym_decrypt_bytea(ciphertext,key) INTO data FROM file_contents WHERE file_id=f.id;

        IF data IS NULL OR encode(digest(data,'sha256'),'hex')<>f.sha256 THEN
            PERFORM fail(503,'storage_unavailable');
        END IF;

        result=jsonb_build_object('status',200,'type','application/octet-stream','base64',replace(encode(data,
            'base64'),E'\n',''),'sha256',f.sha256,
            'disposition','attachment; filename=attachment; filename*=UTF-8'''''||url_encode(f.filename));
    END IF;
END $$;
