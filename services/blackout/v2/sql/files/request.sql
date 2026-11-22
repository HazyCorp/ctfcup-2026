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
    uid uuid=(m->>'user_id')::uuid;
    file_hash text;
    page_limit integer;
    pos record;
    entries refcursor;
    file_status text=q->>'status';

BEGIN
    IF req->>'path'='/api/files' THEN
        kind=q->>'owner_type';
        eid=(q->>'owner_id')::uuid;
        r=file_owner(m,kind,eid,(req->>'method') IN ('POST','CHECK_UPLOAD'));

        IF (req->>'method') IN ('POST','CHECK_UPLOAD') THEN
            name=coalesce(req#>>'{headers,x-file-name}','attachment');
            IF octet_length(name)>2400 OR name ~ '%(?![0-9A-Fa-f]{2})' THEN
                PERFORM fail(400,'invalid_filename');
            END IF;
            name=url_decode(name);

            IF length(name) NOT BETWEEN 1 AND 200 OR name ~ '[[:cntrl:]/\\]' THEN
                PERFORM fail(400,'invalid_filename');
            END IF;

            upload_id=(req#>>'{headers,x-upload-id}')::uuid;
        END IF;

        -- The gateway checks the session, CSRF and write access before reading
        -- the buffered upload. The final POST repeats these checks atomically.
        IF req->>'method'='CHECK_UPLOAD' THEN
            result=jsonb_build_object('status',204);
            RETURN;
        END IF;

        IF req->>'method'='GET' THEN
            IF file_status IS NOT NULL AND file_status NOT IN ('pending','ready','failed') THEN
                PERFORM fail(400,'invalid_status');
            END IF;
            page_limit=page_size(q,100,100);
            SELECT * INTO pos FROM page_position(q->>'cursor');
            OPEN entries FOR
                SELECT to_jsonb(t)-'object_key'-'request_id' FROM files t
                WHERE t.organization_id=oid AND t.owner_type=kind AND t.owner_id=eid
                    AND (file_status IS NULL OR t.status=file_status)
                    AND (pos.after_time IS NULL OR t.created_at<pos.after_time OR
                         (t.created_at=pos.after_time AND t.id>pos.after_id))
                ORDER BY t.created_at DESC,t.id LIMIT page_limit+1;
            result=response(archive_page(entries,page_limit));

        ELSIF req->>'method'='POST' THEN
            data=decode(coalesce(req->>'file_base64',''),'base64');

            IF octet_length(data)>20971520 THEN
                PERFORM fail(413,'file_too_large');
            END IF;

            upload_id=coalesce(upload_id,portal.uuid7());
            file_hash=encode(digest(data,'sha256'),'hex');
            PERFORM pg_advisory_xact_lock(hashtextextended(oid::text||uid::text||upload_id::text,2));
            SELECT * INTO f FROM files WHERE organization_id=oid AND created_by=uid
                AND coalesce(request_id,id)=upload_id FOR UPDATE;

            IF FOUND THEN
                IF f.owner_type<>kind OR f.owner_id<>eid OR f.filename<>name
                    OR f.sha256 IS DISTINCT FROM file_hash THEN
                    PERFORM fail(409,'upload_conflict');
                END IF;

                result=response(to_jsonb(f)-'object_key'-'request_id');
                RETURN;
            END IF;

            PERFORM 1 FROM organizations WHERE id=oid FOR NO KEY UPDATE;
            SELECT coalesce(sum(size_bytes) FILTER (WHERE status='ready'),0), count(*)
                INTO used,file_count FROM files WHERE organization_id=oid;

            IF used+octet_length(data)>524288000 OR file_count>=10000 THEN
                PERFORM fail(413,'org_quota_exceeded');
            END IF;

            INSERT INTO files(id,organization_id,district_id,owner_type,owner_id,filename,content_type,
                size_bytes,sha256,status,object_key,created_by,request_id)
            VALUES(portal.uuid7(),oid,(r->>'district_id')::uuid,kind,eid,name,
                left(coalesce(req#>>'{headers,content-type}','application/octet-stream'),200),
                octet_length(data),file_hash,'ready',token(),uid,upload_id) RETURNING * INTO f;

            key=portal.attachment_data_key(2);
            -- The file key is a random 256-bit secret; salted S2K needs no
            -- password stretching. Existing iterated-S2K ciphertext still decrypts.
            INSERT INTO file_contents(file_id,ciphertext,key_version) VALUES(f.id,pgp_sym_encrypt_bytea(data,key,
                'cipher-algo=aes256,compress-algo=0,s2k-mode=1'),2);

            CALL audit_event(m,f.district_id,'file',f.id,'created',jsonb_build_object('owner_id',eid,
                'size_bytes',f.size_bytes));

            result=response(to_jsonb(f)-'object_key'-'request_id',201);

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

    ELSE
        IF req->>'method'<>'GET' THEN
            PERFORM fail(405,'method_not_allowed');
        END IF;

        SELECT * INTO f FROM files WHERE id=split_part(req->>'path','/',4)::uuid AND status='ready';

        IF NOT FOUND THEN
            PERFORM fail(404,'not_found');
        END IF;

        PERFORM file_owner(m,coalesce(q->>'owner_type',f.owner_type),coalesce((q->>'owner_id')::uuid,f.owner_id),false);
        SELECT pgp_sym_decrypt_bytea(ciphertext,portal.attachment_data_key(key_version)) INTO data
            FROM file_contents WHERE file_id=f.id;

        IF data IS NULL OR encode(digest(data,'sha256'),'hex') IS DISTINCT FROM f.sha256 THEN
            PERFORM fail(503,'storage_unavailable');
        END IF;

        result=jsonb_build_object('status',200,'type','application/octet-stream','base64',replace(encode(data,
            'base64'),E'\n',''),'sha256',f.sha256,
            'disposition','attachment; filename=attachment; filename*=UTF-8'''''||url_encode(f.filename));
    END IF;
END $$;
