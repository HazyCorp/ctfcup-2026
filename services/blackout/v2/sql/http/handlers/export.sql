CREATE OR REPLACE PROCEDURE gateway_export(req jsonb, session_data jsonb, m jsonb, INOUT result jsonb)
LANGUAGE plpgsql AS $$
DECLARE
    q jsonb=coalesce(req->'query','{}');
    r jsonb;
    text_body text;

BEGIN
    r=document_page(m,'asset',q,true);
    SELECT chr(65279)||E'id,district_id,designation,type,restrictions,version\r\n'||coalesce(string_agg(
    csv_cell(x->>'id')||','||csv_cell(x->>'district_id')||','||csv_cell(x->>'designation')||','||csv_cell(x->>'type')||','||csv_cell(x->>'restrictions')||','||csv_cell(x->>'version'),E'\r\n' ORDER BY position),'')||CASE WHEN jsonb_array_length(r->'items')>0 THEN E'\r\n' ELSE '' END INTO text_body FROM jsonb_array_elements(r->'items') WITH ORDINALITY AS rows(x,position);

    result=jsonb_build_object('status',200,'type','text/csv; charset=utf-8','disposition',
        CASE WHEN r ? 'next_cursor' OR q ? 'cursor' THEN 'attachment; filename=assets-page.csv'
             ELSE 'attachment; filename=assets.csv' END,'text',text_body) || (r-'items');
    RETURN;
END $$;
