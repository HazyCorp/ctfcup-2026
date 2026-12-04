# WATERCHIP v1 — frontend

Standalone SPA «WATERCHIP // STATION INTELLIGENCE» for the v2 backend.
Adds telemetry submission, history with time filters, safe comment search,
chip status evaluation and regional water reports on top of the v1 UI.

The UI is served on port `8081`; the backend API stays on `8080`.
The nginx container proxies `/api` and `/health` to the existing `waterchip` service.

## Stack

React 18, TypeScript, Vite, React Router, React Hook Form, Zod, plain isolated CSS.
HTTP via native `fetch`. Fonts (IBM Plex Mono, Oswald, OFL-licensed) are vendored
through `@fontsource` packages — no CDN, no external assets.

## Run with Docker (recommended)

From the version directory (`services/water-chip/v1/`):

```bash
docker compose up --build -d
```

- UI: http://localhost:8081
- Backend: http://localhost:8080 (unchanged)

The checker and official API keep working on `8080` with or without the frontend.

## Local development

```bash
npm ci
npm run dev -- --host 0.0.0.0 --port 5173
```

The Vite dev server proxies `/api` and `/health` to `http://localhost:8080`.

## Tests

```bash
npm run test        # Vitest unit/component tests
npm run test:e2e    # Playwright E2E (requires backend on :8080 and UI on :8081)
```

For E2E, start the full stack with `docker compose up --build -d` first.

## Session

The session token is stored in `localStorage` under `waterchip.v2.session`.
Passwords are never stored. Logout is available in the sidebar.
