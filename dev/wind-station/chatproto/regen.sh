#!/usr/bin/env bash
# Regenerate the compiled protobufs of a wind-station version from proto/chat.proto.
#
# The output is services/wind-station/<version>/gen/chatpb/*.go — the Go gRPC code
# committed into the service. Everything under services/ must have zero comments
# (it ships to teams), so the script strips all `//` comments after protoc-gen-go
# runs (its output only ever has line comments).
#
# protoc and the Go plugins run in Docker (nothing to install on the host).
# Run from the repo root: bash dev/wind-station/chatproto/regen.sh v2
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
VERSION="${1:-v2}"
SRC="$ROOT/services/wind-station/$VERSION"

[ -f "$SRC/proto/chat.proto" ] || { echo "no proto in $SRC" >&2; exit 1; }

docker run --rm -v "$SRC:/src" -w /src golang:1.26-alpine sh -c '
  apk add --no-cache protobuf >/dev/null 2>&1
  go install google.golang.org/protobuf/cmd/protoc-gen-go@v1.36.6
  go install google.golang.org/grpc/cmd/protoc-gen-go-grpc@v1.5.1
  PATH=$PATH:/root/go/bin protoc \
    --go_out=. --go_opt=module=windstation \
    --go-grpc_out=. --go-grpc_opt=module=windstation \
    proto/chat.proto
'

docker run --rm -v "$SRC:/src" -w /src alpine:3.20 sh -c '
  for f in gen/chatpb/chat.pb.go gen/chatpb/chat_grpc.pb.go; do
    sed -i "s|[[:space:]]*//.*$||" "$f"
  done
  chown -R "$(stat -c "%u:%g" gen)" gen 2>/dev/null || true
'

echo "regenerated: $SRC/gen/chatpb (Go, comment-stripped)"
