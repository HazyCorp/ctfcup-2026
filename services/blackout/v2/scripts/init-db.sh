#!/bin/sh
set -eu

export API_PASSWORD="$(cat /run/secrets/api-password)"
export JOBS_PASSWORD="$(cat /run/secrets/jobs-password)"
export FILE_KEY="$(cat /run/secrets/file-key)"
export METRICS_TOKEN="$(cat /run/secrets/metrics-token)"
export DEMO_PASSWORD="$(cat /run/secrets/demo-password)"

set -- psql -v ON_ERROR_STOP=1 --single-transaction --username "${POSTGRES_USER:-postgres}" --dbname "$POSTGRES_DB"

for migration in /opt/blackout/sql/*.sql; do
    set -- "$@" -f "$migration"
done

"$@"
