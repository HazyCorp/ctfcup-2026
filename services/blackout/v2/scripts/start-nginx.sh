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

# The API is a single signer. Keep its activation lock across exec, until all
# old signing workers have exited. Only public keys are written to the journal.
bundle=/run/secrets/oidc-bundle
journal=/var/lib/blackout-oidc
exec 9>"$journal/signer.lock"
flock -nx 9 || { echo "Another OIDC signer is active" >&2; exit 1; }
state=$journal/state.json
if [ ! -s "$state" ]; then
    echo "Missing OIDC activation journal; prepare the deployment secrets or restore the journal" >&2
    exit 1
fi

jq -er '.private_key' "$bundle" > /run/blackout/oidc.pem
jq -ce '{keys: [.current]}' "$bundle" > /run/blackout/jwks.json

# Preserve earlier deadlines across restarts. A previously active key begins
# its single 48-hour retention window when this process takes over signing.
next=$(mktemp "$journal/.activation-XXXXXX")
trap 'rm -f "$next"' EXIT
jq -ce --slurpfile bundle "$bundle" --argjson now "$(date +%s)" '
    if (.current.kid | type) != "string" or (.retired | type) != "array"
        then error("Invalid OIDC activation journal") else . end |
    $bundle[0].current as $new | .current.kid as $old_kid |
    {current: $new, retired:
        ([.retired[] | select(.retire_after > $now and .jwk.kid != $new.kid and .jwk.kid != $old_kid)] +
        (if .current.kid != $new.kid then [{jwk: .current, retire_after: ($now + 172800)}] else [] end))}
' "$state" > "$next"
jq -er '([0, .current], (.retired[] | [.retire_after, .jwk])) |
    "blackout_jwk \(.[0]) \(.[1] | tojson | @base64);"' "$next" > /run/blackout/jwks.conf
chmod 644 "$next"  # public journal, readable for backups under the private deployment directory
sync -f "$next"
mv -f "$next" "$state"
sync -f "$journal"
trap - EXIT
chown root:root /run/blackout/database.conf /run/blackout/jwks.conf
chmod 400 /run/blackout/database.conf /run/blackout/jwks.conf
chown root:blackout /run/blackout/oidc.pem /run/blackout/jwks.json
chmod 440 /run/blackout/oidc.pem /run/blackout/jwks.json

exec /usr/local/nginx/sbin/nginx -g 'daemon off;'
