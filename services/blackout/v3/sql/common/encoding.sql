CREATE OR REPLACE FUNCTION url_encode(t text) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE
    bytes bytea=convert_to(t,'UTF8');
    i integer;
    b integer;
    s text='';

BEGIN
    FOR i IN 0..octet_length(bytes)-1 LOOP
        b=get_byte(bytes,i);

        IF (b BETWEEN 65 AND 90) OR (b BETWEEN 97 AND 122) OR (b BETWEEN 48 AND 57) OR b IN (45,46,95,126)
            THEN
            s=s||chr(b);

        ELSE
            s=s||'%'||upper(lpad(to_hex(b),2,'0'));
        END IF;
    END LOOP;

    RETURN s;
END $$;

CREATE OR REPLACE FUNCTION url_decode(t text) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE
    bytes bytea=''::bytea;
    i integer=1;

BEGIN
    WHILE i<=length(t) LOOP
        IF substr(t,i,1)='%' THEN
            bytes=bytes||decode(substr(t,i+1,2),'hex');
            i=i+3;

        ELSIF substr(t,i,1)='+' THEN
            bytes=bytes||convert_to(' ','UTF8');
            i=i+1;

        ELSE
            bytes=bytes||convert_to(substr(t,i,1),'UTF8');
            i=i+1;
        END IF;
    END LOOP;

    RETURN convert_from(bytes,'UTF8');
END $$;

CREATE OR REPLACE FUNCTION base64url(bytes bytea) RETURNS text LANGUAGE sql IMMUTABLE AS $$ SELECT
    translate(replace(encode(bytes,'base64'),E'\n',''),'+/=','-_') $$;
