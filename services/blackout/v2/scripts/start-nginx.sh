#!/bin/sh
set -eu
umask 077

mkdir -p /run/blackout /tmp/blackout-body
chown root:blackout /run/blackout
chmod 750 /run/blackout
chown blackout:blackout /tmp/blackout-body

api_password=$(cat /run/secrets/api-password)
jobs_password=$(cat /run/secrets/jobs-password)
: "${api_password:?}" "${jobs_password:?}"
case "$api_password$jobs_password" in
    *[!a-f0-9]*) exit 1 ;;
esac

cat > /run/blackout/database.conf <<EOF
blackout_database "host=/run/blackout-pg dbname=blackout user=blackout_api password=$api_password connect_timeout=3 options='-c statement_timeout=5000 -c lock_timeout=2000 -c synchronous_commit=off'";
blackout_jobs_database "host=/run/blackout-pg dbname=blackout user=blackout_jobs password=$jobs_password connect_timeout=3 options='-c statement_timeout=10000 -c lock_timeout=1000'";
EOF

# Compose mounts one immutable generation for this container's lifetime.
bundle=/run/secrets/oidc-bundle
jq -er '.private_key' "$bundle" > /run/blackout/oidc.pem
jq -ce '{keys: [.current]}' "$bundle" > /run/blackout/jwks.json
jq -er '([0, .current], (.retired[] | [.retire_after, .jwk])) |
    "blackout_jwk \(.[0]) \(.[1] | tojson | @base64);"' "$bundle" > /run/blackout/jwks.conf
chown root:root /run/blackout/database.conf /run/blackout/jwks.conf
chmod 400 /run/blackout/database.conf /run/blackout/jwks.conf
chown root:blackout /run/blackout/oidc.pem /run/blackout/jwks.json
chmod 440 /run/blackout/oidc.pem /run/blackout/jwks.json

exec /usr/local/nginx/sbin/nginx -g 'daemon off;'
