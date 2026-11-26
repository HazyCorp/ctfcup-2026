CREATE OR REPLACE PROCEDURE reserve_assets(m jsonb, did uuid, ids jsonb, kind text, eid uuid, starts
    timestamptz, ends timestamptz) LANGUAGE plpgsql AS $$
DECLARE
    aid uuid;
    asset jsonb;

BEGIN
    IF jsonb_typeof(ids) IS DISTINCT FROM 'array' OR jsonb_array_length(ids) NOT BETWEEN 1 AND 100 THEN
        PERFORM fail(400,'assets_required');
    END IF;

    IF starts IS NULL OR ends IS NULL OR ends<=starts THEN
        PERFORM fail(400,'invalid_schedule');
    END IF;

    -- A single deterministic asset lock order prevents reservation races and deadlocks.
    FOR aid IN SELECT DISTINCT value::uuid FROM jsonb_array_elements_text(ids) ORDER BY 1 LOOP
        asset=entity(m,'asset',aid,true);

        IF (asset->>'district_id')::uuid<>did THEN
            PERFORM fail(400,'district_mismatch');
        END IF;

        IF EXISTS(SELECT 1 FROM asset_reservations
            WHERE organization_id=(m->>'organization_id')::uuid AND asset_id=aid
              AND active AND starts_at<ends AND (ends_at>starts OR ends_at<now())
              AND NOT(entity_type=kind AND entity_id=eid)) THEN
            PERFORM fail(409,'equipment_conflict');
        END IF;

        INSERT INTO asset_reservations VALUES(portal.uuid7(),(m->>'organization_id')::uuid,aid,kind,eid,
            starts,ends,true);
    END LOOP;
END $$;
