SET search_path = portal, public;
\getenv public_base_url PUBLIC_BASE_URL

-- Use the browser's origin form for discovery, CSRF and the session cookie.
WITH parsed AS (
    SELECT regexp_match(lower(:'public_base_url'),
        '^(https?)://(\[[a-f0-9:.]+\]|[a-z0-9-]+(?:\.[a-z0-9-]+)*)(?::([0-9]{1,5}))?/*$') AS parts
), input AS (
    SELECT parts[1] AS scheme, parts[2] AS hostname, parts[3]::integer AS port FROM parsed
), normalized AS (
    SELECT scheme, CASE WHEN left(hostname, 1) <> '[' THEN hostname
        WHEN pg_input_is_valid(trim(both '[]' from hostname), 'inet')
        THEN '[' || host(trim(both '[]' from hostname)::inet) || ']' END AS hostname, port FROM input
)
SELECT coalesce(scheme || '://' || hostname || CASE
    WHEN port IS NULL OR (scheme='https' AND port=443) OR (scheme='http' AND port=80) THEN ''
    WHEN port BETWEEN 1 AND 65535 THEN ':' || port END, '') AS origin FROM normalized \gset

SELECT length(:'origin') > 0 AS valid_origin \gset
\if :valid_origin
SELECT EXISTS (SELECT FROM settings WHERE key='public_base_url' AND value IS DISTINCT FROM :'origin') AS changed_issuer \gset
INSERT INTO settings(key, value) VALUES ('public_base_url', :'origin')
ON CONFLICT (key) DO UPDATE SET value=EXCLUDED.value WHERE settings.value<>EXCLUDED.value;
\if :changed_issuer
DELETE FROM oauth_codes;
DELETE FROM oauth_tokens;
UPDATE sessions SET return_to=NULL WHERE return_to IS NOT NULL;
\endif
\else
DO $$ BEGIN RAISE EXCEPTION 'PUBLIC_BASE_URL must be an HTTP or HTTPS origin'; END $$;
\endif
