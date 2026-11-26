CREATE FUNCTION portal_domain_fail(p_status integer,p_code text,p_message text)
RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION USING ERRCODE='P0001',MESSAGE=p_code,
    DETAIL=jsonb_build_object('portal_domain_error',true,'status',p_status,
                              'code',p_code,'message',p_message)::text;
END $$;

-- Submission stays separate from execution: only the Temporal activity applies
-- the transition. This function atomically validates and persists the command,
-- pending document, audit notification and durable Temporal inbox entry.
CREATE FUNCTION portal_submit_workorder(
  p_user uuid,p_org uuid,p_id uuid,p_command uuid,p_version integer,
  p_body jsonb,p_hash text,p_audit uuid,p_event uuid,p_traceparent text
) RETURNS SETOF workorders LANGUAGE plpgsql
SET search_path=pg_catalog,public,pg_temp AS $$
DECLARE
  member memberships;
  document workorders;
  previous workflow_commands;
  action text;
  comment text;
  file_id uuid;
  payload jsonb;
BEGIN
  SELECT m.* INTO member FROM memberships m JOIN users u ON u.id=m.user_id
    WHERE m.user_id=p_user AND m.organization_id=p_org AND m.enabled AND u.enabled;
  IF NOT FOUND THEN
    PERFORM portal_domain_fail(403,'forbidden','Нет доступа к организации');
  END IF;
  SELECT * INTO document FROM workorders WHERE id=p_id AND organization_id=p_org FOR UPDATE;
  IF NOT FOUND THEN
    PERFORM portal_domain_fail(404,'not-found','Объект не найден');
  END IF;
  IF NOT (member.all_districts OR document.district_id=ANY(member.district_ids)) THEN
    PERFORM portal_domain_fail(404,'not-found','Район не найден');
  END IF;
  IF 'crew_lead'=ANY(member.roles)
     AND NOT member.roles && ARRAY['dispatcher','senior_dispatcher','engineer','org_admin']::text[]
     AND document.assignee_id<>p_user THEN
    PERFORM portal_domain_fail(404,'not-found','Наряд не найден');
  END IF;

  -- A retry is recognized before checking the now-stale document version.
  SELECT * INTO previous FROM workflow_commands WHERE id=p_command;
  IF FOUND THEN
    IF previous.organization_id<>p_org OR previous.actor_id<>p_user
       OR previous.entity_type<>'workorder' OR previous.entity_id<>p_id
       OR previous.request_hash<>p_hash THEN
      PERFORM portal_domain_fail(409,'command-conflict','Идентификатор команды уже использован');
    END IF;
    RETURN NEXT document;
    RETURN;
  END IF;
  action := p_body->>'action';
  IF action IS NULL OR action NOT IN ('accept','report','close','cancel') THEN
    PERFORM portal_domain_fail(400,'invalid-action','Неизвестное действие');
  END IF;
  IF p_version IS DISTINCT FROM document.version THEN
    PERFORM portal_domain_fail(409,'version-conflict','Документ изменился. Обновите страницу и повторите действие');
  END IF;
  IF document.pending_command IS NOT NULL OR NOT (
      (action='accept' AND document.status='assigned') OR
      (action='report' AND document.status='accepted') OR
      (action='close' AND document.status='reported') OR
      (action='cancel' AND document.status IN ('assigned','accepted','reported'))) THEN
    PERFORM portal_domain_fail(409,'invalid-state','Действие недоступно на текущем этапе');
  END IF;
  IF action IN ('accept','report') THEN
    IF NOT 'crew_lead'=ANY(member.roles) THEN
      PERFORM portal_domain_fail(403,'forbidden','Недостаточно прав для операции');
    END IF;
    IF document.assignee_id<>p_user THEN
      PERFORM portal_domain_fail(403,'not-assignee','Действие доступно назначенному руководителю бригады');
    END IF;
  ELSIF NOT member.roles && ARRAY['dispatcher','senior_dispatcher']::text[] THEN
    PERFORM portal_domain_fail(403,'forbidden','Недостаточно прав для операции');
  END IF;
  IF action='accept' AND (p_body->'comment' IS NULL OR p_body->'comment'='null'::jsonb) THEN
    comment := '';
  ELSIF jsonb_typeof(p_body->'comment')='string' THEN
    comment := p_body->>'comment';
    IF action<>'accept' THEN
      comment := btrim(comment,chr(1)||chr(2)||chr(3)||chr(4)||chr(5)||chr(6)||chr(7)||chr(8)||
        chr(9)||chr(10)||chr(11)||chr(12)||chr(13)||chr(14)||chr(15)||chr(16)||chr(17)||
        chr(18)||chr(19)||chr(20)||chr(21)||chr(22)||chr(23)||chr(24)||chr(25)||chr(26)||
        chr(27)||chr(28)||chr(29)||chr(30)||chr(31)||chr(32));
    END IF;
  ELSE
    PERFORM portal_domain_fail(400,'invalid-input',
      CASE WHEN action='accept' THEN 'Текст превышает допустимую длину' ELSE 'Некорректное поле: comment' END);
  END IF;
  -- Match Java String.length (UTF-16 code units), including supplementary text.
  IF length(comment)+length(regexp_replace(comment,'[^\U00010000-\U0010FFFF]','','g'))>10000
     OR (action<>'accept' AND length(comment)=0) THEN
    PERFORM portal_domain_fail(400,'invalid-input',
      CASE WHEN action='accept' THEN 'Текст превышает допустимую длину' ELSE 'Некорректное поле: comment' END);
  END IF;
  IF action='report' THEN
    BEGIN
      IF jsonb_typeof(p_body->'file-id') IS DISTINCT FROM 'string' THEN
        PERFORM portal_domain_fail(400,'invalid-id','Некорректный идентификатор');
      END IF;
      file_id := (p_body->>'file-id')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
      PERFORM portal_domain_fail(400,'invalid-id','Некорректный идентификатор');
    END;
    IF NOT EXISTS(SELECT 1 FROM files WHERE id=file_id AND organization_id=p_org
        AND owner_type='workorder' AND owner_id=p_id AND status='ready') THEN
      PERFORM portal_domain_fail(400,'report-file-required','Прикрепите готовый файл отчёта к этому наряду');
    END IF;
  END IF;
  payload := jsonb_build_object('workflow_type','RepairWorkflow','workflow_id',document.workflow_id,
    'organization_id',p_org,'entity_id',p_id,'command_id',p_command,'action',action,
    'actor_id',p_user,'comment',comment,'file_id',file_id,'incident_id',p_body->'incident-id');
  INSERT INTO workflow_commands(id,organization_id,entity_type,entity_id,action,actor_id,request_hash,payload)
    VALUES(p_command,p_org,'workorder',p_id,action,p_user,p_hash,payload);
  UPDATE workorders SET pending_command=p_command,version=version+1,updated_at=now()
    WHERE id=p_id RETURNING * INTO document;
  PERFORM portal_audit_event(p_audit,p_org,document.district_id,p_user,'workorder',p_id,
    'command_requested',jsonb_build_object('command_id',p_command,'action',action),p_traceparent);
  INSERT INTO outbox(id,organization_id,district_id,destination,subject,payload)
    VALUES(p_event,p_org,document.district_id,
      CASE WHEN starts_with(document.workflow_id,'stream/v1/') THEN 'stream' ELSE 'temporal' END,
      'workflow.signal',payload||jsonb_build_object('traceparent',p_traceparent));
  RETURN NEXT document;
END $$;
REVOKE ALL ON FUNCTION portal_domain_fail(integer,text,text) FROM PUBLIC;
REVOKE ALL ON FUNCTION portal_submit_workorder(uuid,uuid,uuid,uuid,integer,jsonb,text,uuid,uuid,text) FROM PUBLIC;
