CREATE OR REPLACE FUNCTION check_asset_parameters(parameters jsonb) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF octet_length(parameters::text)>65536 THEN
        PERFORM fail(400,'parameters_too_large','Параметры оборудования превышают 64 КиБ');
    END IF;
END $$;

CREATE OR REPLACE FUNCTION validated_document(m jsonb, kind text, did uuid, b jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    r jsonb;
    x jsonb;
    ids jsonb;

BEGIN
    IF kind='asset' THEN
        PERFORM required_text(b,'designation',120);
        PERFORM optional_text(b,'restrictions',5000);

        IF coalesce(b->>'type','') NOT IN ('substation','transformer','bus','line','switch','consumer') OR
            jsonb_typeof(coalesce(b->'parameters','{}'))<>'object' THEN
            PERFORM fail(400,'invalid_input');
        END IF;

    ELSIF kind='incident' THEN
        PERFORM required_text(b,'title',200);
        PERFORM optional_text(b,'description',10000);

        IF coalesce(b->>'priority','') NOT IN ('low','normal','high','critical') OR
            coalesce((b->>'affected_consumers')::integer,0) NOT BETWEEN 0 AND 10000000 THEN
            PERFORM fail(400,'invalid_input');
        END IF;

        IF b->>'responsible_id' IS NOT NULL THEN
            PERFORM person(m,did,(b->>'responsible_id')::uuid);
        END IF;

    ELSIF kind='switching' THEN
        PERFORM required_text(b,'title',200);

        IF jsonb_typeof(b->'steps') IS DISTINCT FROM 'array' OR jsonb_array_length(b->'steps') NOT BETWEEN 1
            AND 100 THEN
            PERFORM fail(400,'invalid_input');
        END IF;

        FOR x IN SELECT value FROM jsonb_array_elements(b->'steps') LOOP
            PERFORM required_text(x,'condition',2000);

            IF coalesce(x->>'action','') NOT IN ('open','close') THEN
                PERFORM fail(400,'invalid_action');
            END IF;

            r=entity(m,'asset',(x->>'asset_id')::uuid);

            IF r->>'district_id'<>did::text OR r->>'type'<>'switch' THEN
                PERFORM fail(400,'invalid_equipment');
            END IF;
        END LOOP;

    ELSIF kind='topology' THEN
        IF jsonb_typeof(b->'nodes') IS DISTINCT FROM 'array' OR jsonb_typeof(b->'edges') IS DISTINCT FROM
            'array'
        OR jsonb_array_length(b->'nodes')>1000 OR jsonb_array_length(b->'edges')>5000 THEN
            PERFORM fail(400,
            'invalid_graph');
        END IF;

        IF EXISTS (SELECT 1 FROM jsonb_array_elements(b->'nodes') n
                    WHERE jsonb_typeof(n->'id') IS DISTINCT FROM 'string'
                       OR jsonb_typeof(n->'x') IS DISTINCT FROM 'number'
                       OR jsonb_typeof(n->'y') IS DISTINCT FROM 'number') THEN
            PERFORM fail(400,'invalid_node');
        END IF;
        IF EXISTS (SELECT 1 FROM jsonb_array_elements(b->'edges') e
                    WHERE jsonb_typeof(e->'id') IS DISTINCT FROM 'string'
                       OR jsonb_typeof(e->'source') IS DISTINCT FROM 'string'
                       OR jsonb_typeof(e->'target') IS DISTINCT FROM 'string') THEN
            PERFORM fail(400,'invalid_edge');
        END IF;

        b=canonical_topology(b);
        SELECT coalesce(jsonb_agg(value->>'id'),'[]') INTO ids FROM jsonb_array_elements(b->'nodes');

        IF (SELECT count(DISTINCT value->>'id') FROM
            jsonb_array_elements(b->'edges'))<>jsonb_array_length(b->'edges') THEN
            PERFORM fail(400,'duplicate_edge');
        END IF;

        FOR x IN SELECT value FROM jsonb_array_elements(b->'nodes') LOOP
            r=entity(m,'asset',(x->>'id')::uuid);

            IF r->>'district_id'<>did::text THEN
                PERFORM fail(400,'district_mismatch');
            END IF;
        END LOOP;

        FOR x IN SELECT value FROM jsonb_array_elements(b->'edges') LOOP
            IF NOT (ids ? (x->>'source') AND ids ? (x->>'target') AND x->>'source'<>x->>'target') THEN
                PERFORM fail(400,'invalid_edge');
            END IF;
        END LOOP;

    ELSIF kind IN ('workorder','planned_outage') THEN
        PERFORM required_text(b,'title',200);
        PERFORM optional_text(b,'description',10000);
        PERFORM optional_text(b,'restrictions',5000);

    ELSIF kind='shift' THEN
        PERFORM required_text(b,'summary',10000);
    END IF;
    RETURN b;
END $$;

CREATE OR REPLACE PROCEDURE validate_document(m jsonb, kind text, did uuid, b jsonb) LANGUAGE plpgsql AS $$
BEGIN
    PERFORM validated_document(m,kind,did,b);
END $$;
