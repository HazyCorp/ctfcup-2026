CREATE OR REPLACE PROCEDURE restoration_route(m jsonb, req jsonb, OUT result jsonb)
LANGUAGE plpgsql AS $$
#variable_conflict use_variable
DECLARE
    path text=req->>'path';
    method text=req->>'method';
    b jsonb=coalesce(req->'body','{}');
    q jsonb=coalesce(req->'query','{}');
    parts text[]=string_to_array(trim(both '/' FROM path),'/');
    kind text;
    eid uuid;
    tid uuid;
    action text;
    r jsonb;
    status integer=200;
    snapshot jsonb;

BEGIN
    IF path !~
        '^/api/restoration/(overview|directory|plans|crews|vehicles|materials|warehouses|stock|ledger|calendar|templates)(/[0-9a-f-]+(/(analysis|actions|tasks|comments|report|export|instantiate|approvals|updates)(/[0-9a-f-]+(/actions)?)?)?)?$' THEN
        PERFORM fail(404,'not_found');
    END IF;

    kind=parts[3];
    eid=nullif(parts[4],'')::uuid;
    action=parts[5];
    tid=nullif(parts[6],'')::uuid;

    IF kind='overview' AND eid IS NULL AND method='GET' THEN
        r=restoration_overview(m);

    ELSIF kind='directory' AND eid IS NULL AND method='GET' THEN
        r=restoration_options(m,q->>'kind',q);

    ELSIF kind='stock' AND eid IS NULL THEN
        IF method='GET' THEN
            r=restoration_stock_list(m,q);

        ELSIF method='POST' THEN
            CALL restoration_stock_operation(m,b,r);
            status=201;

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

    ELSIF kind='ledger' AND eid IS NULL AND method='GET' THEN
        r=restoration_ledger_list(m,q);

    ELSIF kind='calendar' AND eid IS NULL AND method='GET' THEN
        r=restoration_calendar(m,q);

    ELSIF kind IN ('crews','vehicles','materials','warehouses') AND action IS NULL THEN
        IF method='GET' THEN
            IF eid IS NULL THEN
                r=restoration_list(m,kind,q);
            ELSE
                r=restoration_entity(m,kind,eid);
            END IF;

        ELSIF (method='POST' AND eid IS NULL) OR (method='PUT' AND eid IS NOT NULL) THEN
            CALL restoration_resource_save(m,kind,eid,b,r);
            status=CASE WHEN eid IS NULL THEN 201 ELSE 200
                END;

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

    ELSIF kind='templates' THEN
        IF method='GET' AND action IS NULL THEN
            IF eid IS NULL THEN
                r=restoration_list(m,kind,q);
            ELSIF q->>'view'='tasks' THEN
                r=restoration_template_page(m,eid,q);
            ELSE
                r=restoration_entity(m,kind,eid);
            END IF;

        ELSIF method='POST' AND eid IS NULL THEN
            CALL restoration_template_save(m,b,r);
            status=201;

        ELSIF method='POST' AND eid IS NOT NULL AND action='instantiate' AND tid IS NULL THEN
            CALL restoration_template_instantiate(m,eid,b,r);
            status=201;

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

    ELSIF kind='plans' THEN
        IF eid IS NULL THEN
            IF method='GET' THEN
                r=restoration_list(m,kind,q);

            ELSIF method='POST' THEN
                CALL restoration_plan_save(m,NULL,b,r);
                status=201;

            ELSE
                PERFORM fail(405,'method_not_allowed');
            END IF;

        ELSIF action IS NULL THEN
            IF method='GET' THEN
                r=restoration_detail(m,eid);

            ELSIF method='PUT' THEN
                CALL restoration_plan_save(m,eid,b,r);

            ELSE
                PERFORM fail(405,'method_not_allowed');
            END IF;

        ELSIF tid IS NULL AND method='GET' THEN
            IF action='analysis' THEN
                r=restoration_analysis(m,eid);

            ELSIF action='approvals' THEN
                PERFORM restoration_entity(m,'plans',eid);
                r=restoration_approval_page(eid,nullif(q->>'cursor','')::uuid);

            ELSIF action='updates' THEN
                PERFORM restoration_entity(m,'plans',eid);
                r=restoration_update_page(eid,q);

            ELSIF action='report' THEN
                IF q ? 'material_id' THEN
                    r=restoration_report_material(m,eid,q);
                ELSE
                    r=restoration_report(m,eid);
                END IF;

            ELSIF action='export' THEN
                result=restoration_export(m,eid);
                RETURN;

            ELSE
                PERFORM fail(404,'not_found');
            END IF;

        ELSIF action='approvals' AND tid IS NOT NULL AND method='GET' AND parts[7] IS NULL THEN
            PERFORM restoration_entity(m,'plans',eid);

            IF q ? 'labels_for' THEN
                SELECT jsonb_build_object('labels',coalesce(s.labels,'{}'::jsonb)) INTO r
                FROM restoration_approvals a LEFT JOIN restoration_approval_stock s
                  ON s.approval_id=a.id AND s.task_id=(q->>'labels_for')::uuid
                WHERE a.plan_id=eid AND a.id=tid;
            ELSE
                SELECT to_jsonb(a)||jsonb_build_object('has_stock_labels',EXISTS(
                    SELECT 1 FROM restoration_approval_stock s WHERE s.approval_id=a.id)) INTO r
                FROM restoration_approvals a WHERE a.plan_id=eid AND a.id=tid;
            END IF;

            IF r IS NULL THEN
                PERFORM fail(404,'not_found');
            END IF;

        ELSIF action='actions' AND tid IS NULL AND method='POST' THEN
            CALL restoration_plan_action(m,eid,b,r);

        ELSIF action='comments' AND tid IS NULL AND method='POST' THEN
            CALL restoration_comment(m,eid,b,r);
            status=201;

        ELSIF action='tasks' THEN
            IF parts[7]='actions' AND tid IS NOT NULL AND method='POST' THEN
                CALL restoration_task_action(m,
                eid,tid,b,r);

            ELSIF parts[7] IS NULL AND ((tid IS NULL AND method='POST') OR (tid IS NOT NULL AND method='PUT'))
                THEN
                CALL restoration_task_save(m,eid,tid,b,r);
                status=CASE WHEN tid IS NULL THEN 201 ELSE 200 END;

            ELSIF parts[7] IS NULL AND tid IS NOT NULL AND method='GET' AND q->>'view'='materials' THEN
                PERFORM restoration_task(m,eid,tid);
                SELECT jsonb_build_object('labels',coalesce(jsonb_object_agg(n.id,jsonb_build_object(
                    'resource_labels',coalesce(n.resource_labels,restoration_stock_labels(n.warehouse_id,n.material_id)),
                    'labels_source',CASE WHEN n.resource_labels IS NULL THEN 'current_directory' ELSE 'requirement' END
                )),'{}'::jsonb)) INTO r FROM restoration_requirements n WHERE n.task_id=tid;
            ELSIF parts[7] IS NULL AND tid IS NOT NULL AND method='DELETE' THEN
                CALL
                restoration_task_delete(m,eid,tid,b,r);

            ELSE
                PERFORM fail(405,'method_not_allowed');
            END IF;

        ELSE
            PERFORM fail(405,'method_not_allowed');
        END IF;

    ELSE
        PERFORM fail(405,'method_not_allowed');
    END IF;

    result=response(r,status);
END $$;

