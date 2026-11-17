CREATE OR REPLACE PROCEDURE gateway_export(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    q jsonb=coalesce(req->'query','{}');
    r jsonb;
    text_body text;

BEGIN
    r=list_entities(m,'asset',q->>'q');
    SELECT chr(65279)||E'id,district_id,designation,type,restrictions,version\r\n'||coalesce(string_agg(
    csv_cell(x->>'id')||','||csv_cell(x->>'district_id')||','||csv_cell(x->>'designation')||','||csv_cell(x->>'type')||','||csv_cell(x->>'restrictions')||','||csv_cell(x->>'version'),E'\r\n'),'')||E'\r\n' INTO text_body FROM jsonb_array_elements(r->'items') x;

    result=jsonb_build_object('status',200,'type','text/csv; charset=utf-8','disposition',
        'attachment; filename=assets.csv','text',text_body);
    RETURN;
END $$;
