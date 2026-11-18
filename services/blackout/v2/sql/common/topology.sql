-- Read legacy graph spellings without modifying the stored document. An ambiguous
-- graph can still be inspected and repaired, but cannot be published or simulated.
CREATE OR REPLACE FUNCTION canonical_topology(b jsonb, for_display boolean DEFAULT false)
    RETURNS jsonb LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    nodes jsonb;
    edges jsonb;
    unique_nodes integer;
BEGIN
    BEGIN
        SELECT coalesce(jsonb_agg(jsonb_build_object('id',(n->>'id')::uuid,'x',n->'x','y',n->'y')
                   ORDER BY pos),'[]'), count(DISTINCT (n->>'id')::uuid)
          INTO nodes,unique_nodes FROM jsonb_array_elements(b->'nodes') WITH ORDINALITY AS node(n,pos);
        IF unique_nodes=jsonb_array_length(nodes) THEN
            SELECT coalesce(jsonb_agg(jsonb_build_object('id',e->'id','source',(e->>'source')::uuid,
                       'target',(e->>'target')::uuid) ORDER BY pos),'[]')
              INTO edges FROM jsonb_array_elements(b->'edges') WITH ORDINALITY AS edge(e,pos);
            RETURN b || jsonb_build_object('nodes',nodes,'edges',edges);
        ELSIF NOT for_display THEN
            PERFORM fail(400,'duplicate_node');
        END IF;
    EXCEPTION WHEN invalid_text_representation THEN
        IF NOT for_display THEN
            PERFORM fail(400,'invalid_id');
        END IF;
    END;

    -- Keep ambiguous spellings for editing, with the same graph fields as a valid document.
    SELECT coalesce(jsonb_agg(jsonb_build_object('id',n->'id','x',n->'x','y',n->'y') ORDER BY pos),'[]')
      INTO nodes FROM jsonb_array_elements(b->'nodes') WITH ORDINALITY AS node(n,pos);
    SELECT coalesce(jsonb_agg(jsonb_build_object('id',e->'id','source',e->'source','target',e->'target')
               ORDER BY pos),'[]')
      INTO edges FROM jsonb_array_elements(b->'edges') WITH ORDINALITY AS edge(e,pos);
    RETURN b || jsonb_build_object('nodes',nodes,'edges',edges,'invalid_graph',true);
END $$;

CREATE OR REPLACE FUNCTION list_topology(m jsonb, published_only boolean) RETURNS jsonb
    LANGUAGE sql STABLE AS $$
    SELECT jsonb_build_object('items',coalesce(jsonb_agg(canonical_topology(to_jsonb(t),true)
               ORDER BY t.created_at DESC,t.id),'[]'))
      FROM (SELECT * FROM topology_versions
             WHERE organization_id=(m->>'organization_id')::uuid AND visible(m,district_id)
               AND (NOT published_only OR status='published')
             ORDER BY created_at DESC,id LIMIT 500) t
$$;
