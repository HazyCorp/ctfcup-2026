-- Before parameter keys were treated as strings, the HTTP encoder exposed
-- the name of each Clojure keyword and replaced hyphens with underscores.
CREATE FUNCTION pg_temp.asset_parameter_wire_keys(doc jsonb) RETURNS jsonb
LANGUAGE plpgsql IMMUTABLE STRICT AS $$
BEGIN
    CASE jsonb_typeof(doc)
        WHEN 'object' THEN
            RETURN coalesce((
                WITH RECURSIVE names AS (
                    SELECT key, value, replace(CASE WHEN key='/'
                        THEN key ELSE substr(key,strpos(key,'/')+1) END, '-', '_') AS wire
                    FROM jsonb_each(doc)
                ), ranked AS (
                    SELECT *, row_number() OVER (
                        PARTITION BY wire ORDER BY (key=wire) DESC, key COLLATE "C"
                    ) AS position FROM names
                ), chosen AS (
                    SELECT key,wire FROM ranked WHERE position=1
                ), retained(original,slot) AS (
                    -- If two keys had the same public name, keep the other
                    -- value at its stored key whenever that key remains free.
                    SELECT key,key FROM ranked WHERE position>1
                    UNION ALL
                    SELECT r.original,c.key FROM retained r JOIN chosen c ON c.wire=r.slot
                ), mapping(key,wire) AS (
                    SELECT key,wire FROM chosen
                    UNION ALL
                    SELECT original,slot FROM retained r
                    WHERE NOT EXISTS (SELECT FROM chosen c WHERE c.wire=r.slot)
                )
                SELECT jsonb_object_agg(m.wire,pg_temp.asset_parameter_wire_keys(n.value))
                FROM mapping m JOIN names n ON n.key=m.key
            ), '{}');
        WHEN 'array' THEN
            RETURN coalesce((SELECT jsonb_agg(pg_temp.asset_parameter_wire_keys(value) ORDER BY ord)
                FROM jsonb_array_elements(doc) WITH ORDINALITY AS items(value,ord)), '[]');
        ELSE RETURN doc;
    END CASE;
END $$;

-- Keep every stored value, including imported records whose old wire names
-- collided. Only rewrite rows whose public representation actually changes.
WITH converted AS MATERIALIZED (
    SELECT id, pg_temp.asset_parameter_wire_keys(parameters) AS parameters FROM assets
    WHERE parameters::text ~ '[-/]'
)
UPDATE assets a SET parameters=c.parameters FROM converted c
WHERE a.id=c.id AND a.parameters IS DISTINCT FROM c.parameters;

DROP FUNCTION pg_temp.asset_parameter_wire_keys(jsonb);
