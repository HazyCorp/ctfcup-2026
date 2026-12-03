CREATE OR REPLACE FUNCTION measurement_history(m jsonb, aid uuid, q jsonb) RETURNS jsonb LANGUAGE plpgsql
    AS $$
DECLARE
    finish timestamptz=coalesce((q->>'to')::timestamptz,now());
    start timestamptz;
    resolution text=coalesce(q->>'resolution','auto');
    horizon interval;
    rows jsonb;
    max_rows integer;
    bucket_from timestamptz;
    bucket_to timestamptz;

BEGIN
    PERFORM entity(m,'asset',aid);
    start=coalesce((q->>'from')::timestamptz,finish-interval '15 minutes');

    IF resolution='auto' THEN
        resolution=CASE WHEN finish-start<=interval '15 minutes' AND start>=now()-interval '7 days' THEN 'raw'
    WHEN finish-start<=interval '7 days' AND start>=now()-interval '90 days' THEN 'minute' ELSE 'hour' END;
    END IF;

    horizon=CASE resolution WHEN 'raw' THEN interval '7 days' WHEN 'minute' THEN interval '90 days' WHEN
        'hour' THEN interval '365 days' END;

    IF horizon IS NULL OR finish<=start OR finish-start>horizon OR finish>now()+interval '5 minutes' OR
        start<now()-horizon-interval '1 minute' THEN
        PERFORM fail(400,'invalid_interval');
    END IF;

    max_rows=CASE resolution WHEN 'raw' THEN 1000 ELSE 10000 END;

    IF resolution='raw' THEN
        SELECT coalesce(jsonb_agg(to_jsonb(t)),'[]') INTO rows FROM (SELECT value,unit,quality,measured_at,
            received_at,source_id,epoch,sequence,event_id FROM telemetry_history WHERE
            organization_id=(m->>'organization_id')::uuid AND asset_id=aid AND measured_at>=start AND
            measured_at<finish AND received_at>now()-horizon ORDER BY measured_at DESC,received_at DESC,event_id LIMIT
            1001) t;

    ELSE
        bucket_from=date_trunc(resolution,start);
        bucket_to=date_trunc(resolution,finish);
        IF bucket_to<finish THEN bucket_to=bucket_to+('1 '||resolution)::interval; END IF;
        SELECT coalesce(jsonb_agg(to_jsonb(t)),'[]') INTO rows FROM (SELECT sum_value/sample_count AS value,
            min_value,max_value,'sample_mean' AS aggregation,unit,unit<>'' AS unit_verified,
            CASE quality_rank WHEN 0 THEN 'good' WHEN 1 THEN 'uncertain' WHEN 2 THEN 'bad' ELSE 'invalid'
            END quality,bucket AS measured_at,source_id,sample_count FROM telemetry_aggregates WHERE
            organization_id=(m->>'organization_id')::uuid AND asset_id=aid AND interval_kind=resolution AND
            bucket>=bucket_from AND bucket<bucket_to ORDER BY bucket DESC,source_id,unit LIMIT 10001)
            t;
    END IF;

    RETURN jsonb_build_object('from',start,'to',finish,'resolution',resolution,'truncated',
        jsonb_array_length(rows)>max_rows,'items',CASE WHEN jsonb_array_length(rows)>max_rows THEN
        rows-max_rows ELSE rows END) ||
        CASE WHEN bucket_from IS NULL THEN '{}'::jsonb
             ELSE jsonb_build_object('bucket_from',bucket_from,'bucket_to',bucket_to) END;
END $$;
