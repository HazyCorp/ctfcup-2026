#!/bin/sh
set -eu
export POSTGRES_PWD="$(cat /run/infra-secrets/temporal-password)"
exec /etc/temporal/entrypoint.sh autosetup
