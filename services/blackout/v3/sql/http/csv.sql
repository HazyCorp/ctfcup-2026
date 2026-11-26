CREATE OR REPLACE FUNCTION csv_cell(s text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT '"'||replace(CASE WHEN coalesce(s,'') ~ '^\s*[=+@-]' THEN ''''||s ELSE coalesce(s,'') END,'"',
        '""')||'"'
$$;
