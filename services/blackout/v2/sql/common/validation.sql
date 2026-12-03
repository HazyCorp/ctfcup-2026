CREATE OR REPLACE FUNCTION fail(status integer, code text, message text DEFAULT NULL) RETURNS void LANGUAGE
    plpgsql AS $$
BEGIN
    RAISE EXCEPTION USING ERRCODE='P0001', MESSAGE=code,
    DETAIL=jsonb_build_object('status',status,'body',jsonb_build_object('error',jsonb_build_object('code',
        code,'message',coalesce(message,code))))::text;
END $$;

CREATE OR REPLACE FUNCTION required_text(b jsonb, k text, maxlen integer) RETURNS text LANGUAGE plpgsql AS $$
BEGIN
    IF jsonb_typeof(b->k) IS DISTINCT FROM 'string' OR length(trim(b->>k)) NOT BETWEEN 1 AND maxlen THEN
        PERFORM fail(400,'invalid_input','Некорректное поле: '||k);
    END IF;

    RETURN trim(b->>k);
END $$;

CREATE OR REPLACE FUNCTION optional_text(b jsonb, k text, maxlen integer) RETURNS text LANGUAGE plpgsql AS $$
BEGIN
    IF NOT b ? k OR b->k='null'::jsonb THEN
        RETURN '';
    END IF;

    IF jsonb_typeof(b->k)<>'string' OR length(b->>k)>maxlen THEN
        PERFORM fail(400,'invalid_input');
    END IF;

    RETURN b->>k;
END $$;

CREATE OR REPLACE FUNCTION password_valid(p text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF p IS NULL OR length(p) NOT BETWEEN 12 AND 72 OR octet_length(p)>72 THEN
        PERFORM fail(400,'invalid_password');
    END IF;
END $$;
