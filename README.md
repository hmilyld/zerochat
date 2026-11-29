# ZeroChat — Private Communication, Zero Trust

End-to-end encrypted ephemeral messaging. One-time burn-after-reading messages and encrypted chat rooms — all encryption happens in your browser or on your device. The server never sees your content.

## Features

- **One-Time Messages** — text or image, AES-256-GCM encrypted, auto-destroyed after viewing.
- **Encrypted Chat Rooms** — ECDH-X25519 key exchange + AES-256-GCM per-message encryption.
- **Android Client** — native Kotlin/Compose client using the ZC/1 protocol.
- **Blind Relay** — a separate ZC/1 relay that forwards frames without reading message payloads.
- **Zero Trust** — no registration, no cookies, no tracking. Keys never leave your device.

## Repository layout

| Path | Description |
| --- | --- |
| `packages/backend` | Express 5 + `ws` + Redis HTTP/WS service for the web app |
| `packages/frontend` | React 19 + Vite 6 + TailwindCSS 4 web client |
| `packages/shared` | Shared types and `@noble` crypto helpers for the web app |
| `packages/relay` | ZC/1 blind relay, deployed independently |
| `packages/android` | Native Android client (7 Gradle modules) |
| `docs` | Protocol, API, deployment and release docs |

## Tech stack

| Layer | Tech |
| --- | --- |
| Frontend | React 19, Vite 6, TypeScript, TailwindCSS 4, shadcn/ui |
| Backend | Node.js 22, Express 5, ws, TypeScript |
| Storage | Redis 7 (ioredis) |
| Relay | Node.js 22, ws, TypeScript |
| Android | Kotlin, Compose, JDK 21 |
| Crypto | @noble/ciphers (AES-GCM), @noble/curves (X25519) |

## Requirements

- Node.js >= 22
- pnpm 10 (the repo pins `pnpm@10.34.9` via `packageManager`)
- Docker (for Redis in development, or for the production image)
- JDK 21 + Android SDK only for the Android client

## Development

```bash
pnpm install

# Recommended: starts a passwordless local Redis, backend and frontend
make dev

# Manual: start a local Redis and point the backend at it
docker run -d --name zerochat-redis-dev -p 6379:6379 redis:7-alpine
printf 'REDIS_URL=redis://127.0.0.1:6379\n' > .env.local
pnpm dev:backend    # http://localhost:3001
pnpm dev:frontend   # http://localhost:5173
```

Stop services started by `make dev` with `make dev-stop`.

Local development uses a passwordless Redis bound to `127.0.0.1`. Production should always set `REDIS_PASSWORD` in `.env` (see `.env.example`).

### Checks

```bash
pnpm format:check   # Prettier
pnpm lint           # ESLint
pnpm typecheck      # shared + backend + frontend + relay
pnpm test           # shared, backend, frontend and relay tests
pnpm test:coverage  # coverage for shared/backend/frontend
pnpm build          # frontend production build
pnpm build:relay    # relay production build
```

### Android

See [`packages/android/README.md`](packages/android/README.md).

```bash
cd packages/android
./gradlew :core:crypto:test :core:network:test :core:data:testDebugUnitTest :feature:update:testDebugUnitTest
./gradlew :app:assembleDebug
```

## Production (Docker)

```bash
cp .env.example .env
# edit .env and set at least REDIS_PASSWORD
make up
docker compose ps
```

All web services run in one container: frontend on `5173`, backend on `3001`, Redis on `6379`.
The compose file binds these ports to `127.0.0.1`.

**A reverse proxy is required in production.** The frontend calls same-origin `/api` and `/ws`; nginx/caddy must forward those paths to the backend. See [`docs/DEPLOY-WEB.md`](docs/DEPLOY-WEB.md) for a complete nginx example. Behind a trusted proxy, set `TRUST_PROXY=1` so rate limiting sees real client IPs.

### Deploy from GHCR

The server does not need a local build; pull the published image:

```bash
APP_TAG=latest docker compose pull
docker compose up -d
```

Pin `APP_TAG` to a web release tag (`web-v<semver>`) for a reproducible deploy; it defaults to `latest`. Images published before the split remain available as `v0.5.x`.

## Environment variables

| Variable | Default | Description |
| --- | --- | --- |
| `REDIS_PASSWORD` | *required* | Redis password used by the container |
| `PORT` | 3001 | Backend port inside the container |
| `FRONTEND_PORT` | 5173 | Host port for the frontend |
| `CORS_ORIGIN` | `http://localhost:5173` | Allowed CORS origin; same-origin reverse proxy needs no CORS |
| `MESSAGE_TTL_SECONDS` | 3600 | One-time message TTL |
| `ROOM_TTL_SECONDS` | 3600 | Empty room TTL |
| `ROOM_IDLE_SECONDS` | 3600 | Room TTL after both seats are occupied |
| `TRUST_PROXY` | `1` in compose | Trust one reverse-proxy hop for `req.ip`; set `0` when exposing the backend directly |

## Documentation

- [`docs/PROTOCOL.md`](docs/PROTOCOL.md) — ZC/1 wire protocol
- [`docs/WEB-API.md`](docs/WEB-API.md) — web HTTP/WS contract
- [`docs/DEPLOY-WEB.md`](docs/DEPLOY-WEB.md) — web deployment and nginx
- [`docs/DEPLOY-RELAY.md`](docs/DEPLOY-RELAY.md) — relay deployment
- [`docs/RELEASE.md`](docs/RELEASE.md) — release process
- [`docs/ANDROID.md`](docs/ANDROID.md) — Android implementation notes
- [`docs/UPDATE.md`](docs/UPDATE.md) — Android in-app update feed and release assets

## CI/CD

Push to `master` or opening a PR runs format, lint, typecheck, build and tests. It does **not** publish an image.

The web image is published only when a `web-v*` tag is pushed, or when the `CI/CD Pipeline` workflow is manually dispatched with a web tag. Published tags are `web-v<semver>`, `sha-<commit>` and `latest`. No registry secrets are needed: the workflow authenticates with `GITHUB_TOKEN`.

The relay image (`ghcr.io/hmilyld/zchat-relay`) is published on `relay-v*` tags (or a manual `Relay Image` dispatch) with `relay-v<semver>`, `sha-<commit>` and `latest`. Android builds and signed APK releases are handled by `android.yml` and `release-apk.yml`; only Android creates a GitHub Release, which keeps `releases/latest/download/update.json` valid for the in-app updater.

## Security

Please report vulnerabilities privately via [SECURITY.md](SECURITY.md). Do not include real keys, room codes, tickets or message plaintext in issues or logs.

## License

[MIT](LICENSE)
