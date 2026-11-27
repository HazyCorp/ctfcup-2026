#!/usr/bin/env bash
# Regenerate the compiled protobufs of wind-station v2 from proto/chat.proto.
#
# Two artifacts:
#   1. services/wind-station/v2/gen/chatpb/*.go — the Go gRPC code committed
#      into the service. Everything under services/ must have zero comments
#      (it ships to teams), so the script strips all `//` comments after
#      protoc-gen-go runs (its output only ever has line comments).
#   2. sploits/wind-station/v2/chat_pb2.py — the generated Python module the
#      vuln-3 exploit imports instead of hand-decoding protobufs.
#
# protoc and the Go plugins run in Docker (nothing to install on the host).
# Run from the repo root: bash dev/wind-station/chatproto/regen.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
V2="$ROOT/services/wind-station/v2"
SPOITS="$ROOT/sploits/wind-station/v2"

docker run --rm -v "$V2:/src" -w /src golang:1.26-alpine sh -c '
  apk add --no-cache protobuf >/dev/null 2>&1
  go install google.golang.org/protobuf/cmd/protoc-gen-go@v1.36.6
  go install google.golang.org/grpc/cmd/protoc-gen-go-grpc@v1.5.1
  PATH=$PATH:/root/go/bin protoc \
    --go_out=. --go_opt=module=windstation \
    --go-grpc_out=. --go-grpc_opt=module=windstation \
    proto/chat.proto
'

docker run --rm -v "$V2:/src" -w /src alpine:3.20 sh -c '
  for f in gen/chatpb/chat.pb.go gen/chatpb/chat_grpc.pb.go; do
    sed -i "s|[[:space:]]*//.*$||" "$f"
  done
  chown -R "$(stat -c "%u:%g" gen)" gen 2>/dev/null || true
'

docker run --rm -v "$V2:/src" -w /src python:3.12-alpine sh -c '
  apk add --no-cache protobuf >/dev/null 2>&1
  protoc --python_out=/tmp --proto_path=proto proto/chat.proto
  cat /tmp/chat_pb2.py
' > "$SPOITS/chat_pb2.py"

echo "regenerated:"
echo "  $V2/gen/chatpb (Go, comment-stripped)"
echo "  $SPOITS/chat_pb2.py (Python, for exploit_v3)"
