# wind-station v2

Weather-observer community service. The whole directory ships to teams;
the service must build and run from a plain `docker compose up -d --build`.

## Stack

| container | tech | host port | role |
|---|---|---|---|
| wind-station-web | Next.js 15 (standalone, custom `server.mjs`) | 8080 | the site; rewrites `/api/*` to the api and tunnels the chat websocket upgrade |
| wind-station-api | Go | 8081 | the JSON api (dev only; 8080 is the game port) |
| wind-station-chat | Go | 8083 | chat service: gRPC (h2c) + websocket, MongoDB storage, Redis response cache |
| wind-station-admin | React + Vite on nginx | 8082 | admin SPA |
| wind-station-db | Postgres 17 | — | users, sessions, contexts, observations, uploads; tickets and replies under a separate role |
| wind-station-mongo | MongoDB 7 | — | chat rooms and messages |
| wind-station-cache | Redis 7 | — | chat response cache |
| wind-station-storage | Silo (`pgsty/silo`, a maintained MinIO fork) | — | S3 attachments (`wind-uploads` bucket, root creds via `MINIO_ROOT_*`) |

The game port is 8080: the checksystem and exploits only need it; 8083 is a
published additional container port.

## Layout

- `web/` — the site (pages, client JS, `server.mjs`).
- `api/` — api Dockerfile; sources live in `cmd/api` and `internal/*` at this
  level (one Go module for both services).
- `chat/` — chat Dockerfile, mongo init script; sources in `cmd/chat` and
  `internal/chatsrv`.
- `proto/` + `gen/` — gRPC contract and its committed generated code
  (regeneration lives outside, in `dev/wind-station/chatproto/regen.sh`).
- `admin/` — the admin SPA.

## Local run

```bash
docker compose up -d --build     # site http://127.0.0.1:8080
docker compose logs -f
docker compose down -v
```
