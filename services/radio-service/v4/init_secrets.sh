#!/usr/bin/env bash
# One-time setup for this version. Generates ./secrets and ./.env.
# Usage: ./init_secrets.sh
set -euo pipefail
cd "$(dirname "$0")"
PROJ="radio-dist-v4"
mkdir -p secrets
if docker volume inspect "${PROJ}_pgdata" >/dev/null 2>&1; then
    echo "${PROJ}_pgdata already exists -- Postgres already initialised." >&2
    echo "Use ./generate_secrets.sh to rotate the cluster secret only, or" >&2
    echo "docker volume rm ${PROJ}_pgdata for a full reset (destroys data)." >&2
    exit 1
fi
openssl rand -hex 32 > secrets/cluster_secret
openssl rand -base64 24 | tr -d '\n' > secrets/db_password
openssl rand -hex 32 > secrets/db_app_password
openssl rand -hex 32 > secrets/db_cleaner_password
chmod 644 secrets/cluster_secret secrets/db_password secrets/db_app_password secrets/db_cleaner_password
[ -f .env ] || cp .env.example .env
echo "Generated secrets/ and .env for ${PROJ}."
echo "Start it with:  docker compose up -d --build"
