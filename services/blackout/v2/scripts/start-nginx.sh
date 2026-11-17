#!/bin/sh
set -eu

mkdir -p /run/blackout /tmp/blackout-body
chown blackout:blackout /tmp/blackout-body
umask 077

api_password=$(cat /run/secrets/api-password)
jobs_password=$(cat /run/secrets/jobs-password)

case "$api_password$jobs_password" in
    *[!a-f0-9]*)
        exit 1
        ;;
esac

cat > /run/blackout/database.conf <<EOF
blackout_database "host=/run/blackout-pg dbname=blackout user=blackout_api password=$api_password connect_timeout=3 options='-c statement_timeout=5000 -c lock_timeout=2000 -c synchronous_commit=off'";
blackout_jobs_database "host=/run/blackout-pg dbname=blackout user=blackout_jobs password=$jobs_password connect_timeout=3 options='-c statement_timeout=10000 -c lock_timeout=1000'";
EOF

cp /run/secrets/oidc-key /run/blackout/oidc.pem
cp /run/secrets/oidc-jwks /run/blackout/jwks.json
chown -R blackout:blackout /run/blackout

exec /usr/local/nginx/sbin/nginx -g 'daemon off;'
