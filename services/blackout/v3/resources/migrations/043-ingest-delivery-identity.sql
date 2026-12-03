-- A stream sequence can be reused after a broker restore. The receipt binds the
-- source packet and its immutable broker metadata, independently of the retry count.
ALTER TABLE failed_messages ADD COLUMN delivery_hash bytea UNIQUE;
CREATE FUNCTION public.portal_record_ingest_failure(p_id uuid,p_legacy_id uuid,p_delivery_hash bytea,
    p_published timestamptz,p_org uuid,p_district uuid,p_subject text,p_payload text,p_attempts integer)
RETURNS uuid LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
DECLARE
    saved uuid;
BEGIN
    IF octet_length(p_delivery_hash) IS DISTINCT FROM 32 OR p_published IS NULL THEN
        RAISE EXCEPTION 'Invalid delivery identity';
    END IF;
    -- Adopt an exact pre-upgrade delivery. An older diagnostic cannot describe
    -- a packet published later by a new stream with the same sequence number.
    UPDATE public.failed_messages SET delivery_hash=p_delivery_hash
    WHERE id=p_legacy_id AND delivery_hash IS NULL AND handler='ingest' AND subject=p_subject
        AND payload_base64=p_payload AND created_at>=p_published
    RETURNING id INTO saved;
    IF FOUND THEN RETURN saved; END IF;

    INSERT INTO public.failed_messages(id,organization_id,district_id,handler,subject,payload_base64,
                                       error_code,deliveries,delivery_hash)
    VALUES(p_id,p_org,p_district,'ingest',p_subject,p_payload,'telemetry_processing_failed',p_attempts,p_delivery_hash)
    ON CONFLICT(delivery_hash) DO NOTHING RETURNING id INTO saved;
    IF FOUND THEN RETURN saved; END IF;
    SELECT id INTO STRICT saved FROM public.failed_messages
      WHERE delivery_hash=p_delivery_hash AND handler='ingest' AND subject=p_subject AND payload_base64=p_payload;
    RETURN saved;
END $$;
REVOKE ALL ON FUNCTION public.portal_record_ingest_failure(uuid,uuid,bytea,timestamptz,uuid,uuid,text,text,integer) FROM PUBLIC;
