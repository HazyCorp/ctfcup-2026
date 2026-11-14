# radio service — v2 (self-contained)

This whole folder is the deliverable for version **v2**: prebuilt stripped
binaries, `Dockerfile`, per-version `docker-compose.yml`, `assets/` and secret
scripts. Deploy it with Docker Compose — no other files needed.

```
v2/
├── docker-compose.yml   # full stack for v2 (front+5 services+proxy+pg+redis)
├── Dockerfile           # runtime image from ./bin/<service>
├── bin/                 # front, auth, social, playlist, comment, stream
├── assets/radio.wav
├── .env.example         # RADIO_PORT
├── init_secrets.sh      # generate secrets/ + .env (first time)
├── generate_secrets.sh  # rotate cluster_secret
└── README.md
```

## Start

```sh
./init_secrets.sh
docker compose up -d --build
```

Reachable at `http://<host>:${{RADIO_PORT:-8080}}` (port in `.env`).
Stop: `docker compose down` (add `-v` to wipe the Postgres volume).

All services are hardened: no shells/interpreters, Front only on internal
networks, the single public entry point is a minimal TCP proxy (socat).
