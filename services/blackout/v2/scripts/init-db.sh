#!/bin/sh
set -eu

# The root entrypoint has validated and staged these files for the postgres UID.
API_PASSWORD=$(cat /run/blackout-admin/api-password)
JOBS_PASSWORD=$(cat /run/blackout-admin/jobs-password)
METRICS_TOKEN=$(cat /run/blackout-admin/metrics-token)
DEMO_PASSWORD=$(cat /run/blackout-admin/demo-password)
: "${API_PASSWORD:?}" "${JOBS_PASSWORD:?}" "${METRICS_TOKEN:?}" "${DEMO_PASSWORD:?}"
export API_PASSWORD JOBS_PASSWORD METRICS_TOKEN DEMO_PASSWORD

set -- psql -v ON_ERROR_STOP=1 --single-transaction --username "${POSTGRES_USER:-postgres}" --dbname "$POSTGRES_DB"

for migration in /opt/blackout/sql/*.sql; do
    set -- "$@" -f "$migration"
done

"$@"
