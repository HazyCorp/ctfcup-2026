#!/usr/bin/env bash
# Rotates ./secrets/cluster_secret (db_password / db_app_password /
# db_cleaner_password are read only at first initdb).
# Usage: ./generate_secrets.sh
set -euo pipefail
cd "$(dirname "$0")"
openssl rand -hex 32 > secrets/cluster_secret
chmod 644 secrets/cluster_secret
echo "Rotated secrets/cluster_secret. Recreate the stack:"
echo "  docker compose up -d --force-recreate"
