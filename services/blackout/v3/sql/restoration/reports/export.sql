CREATE OR REPLACE FUNCTION restoration_export(m jsonb, plan_id uuid) RETURNS jsonb LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    report jsonb=restoration_report(m,plan_id);
    body text;

BEGIN
    SELECT
        chr(65279)||E'Порядок,Работа,Статус,Плановое начало,Плановый конец,Начало,Окончание,Принял,Отчёт\r\n'||
      coalesce(string_agg(csv_cell(j->>'sequence')||','||csv_cell(j->>'title')||','||csv_cell(j->>'status')||','||
      csv_cell(j->>'planned_start')||','||csv_cell(j->>'planned_end')||','||csv_cell(j->>'started_at')||','||
      csv_cell(j->>'finished_at')||','||csv_cell(j->>'accepted_by_name')||','||csv_cell(j->>'completion_report'),E'\r\n'),'')||E'\r\n'
      INTO body FROM jsonb_array_elements(report->'tasks') j;

    RETURN jsonb_build_object('status',200,'type','text/csv; charset=utf-8','text',body,
        'disposition','attachment; filename=restoration-'||plan_id||'.csv');
END $$;
