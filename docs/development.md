# Development guide

See also [configuration.md](configuration.md) and [architecture.md](architecture.md).

## Repository layout

```
rfi-portal/
  README.md                 product intro, quick start, deployment and operations notes
  docker-compose.yml        Postgres, Keycloak, Mailpit, ClamAV (+ backend, frontend with profile app)
  .env.example              template for .env (variable names; scripts/gen-env.sh writes the real one)
  scripts/gen-env.sh        adds missing secrets to .env, writes the realm import file, e2e env and DEFAULTS.md
  backend/                  Spring Boot 3.5 / Java 21 API
    src/main/java/com/rfiportal/
      admin/ audit/ bank/ common/ files/ keycloak/ notify/ qa/ response/ retention/ rfi/ security/ user/ vendor/
    src/main/resources/     application.yml, application-dev.yml, db/migration/V1..V8
    src/test/               JUnit + Testcontainers (Postgres)
    Dockerfile
  frontend/                 React 18 + Vite + TypeScript SPA
    src/                    api/ auth/ components/ layout/ pages/ survey/ theme/ styles/
    e2e/                    Playwright end-to-end tests
    nginx.conf, security-headers.inc, Dockerfile
  keycloak/
    rfi-realm.template.json realm structure (roles, clients, MFA flow); generated/ (gitignored) holds the import file with the seeded users
    themes/firstrfp/        login theme
  docs/                     this documentation, diagrams/, ui-preview/ screenshots, superpowers/ design history
```

## Prerequisites

Java 21 (the Maven wrapper is included), Node 22 and npm, Docker with Compose v2 (Testcontainers needs it for backend
tests), plus `openssl` and `python3` (3.8+) for `scripts/gen-env.sh`. About 6 GB of memory for the full stack (ClamAV alone is limited to 3 GB).

## Running locally

Infrastructure only (Postgres :5432, Keycloak :8180, Mailpit :1025/:8025, ClamAV :3310):

```
docker compose up -d
```

Backend (profile `dev` supplies dev-only secrets; add `RFI_CLAMAV_ENABLED=false` to skip waiting for ClamAV):

```
cd backend
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

Frontend (http://localhost:5173, `/api` is proxied to `localhost:8080`):

```
cd frontend
npm install
npm run dev
```

Open the app as `http://localhost:5173` (the realm only allows that origin, not `127.0.0.1`). The seeded dev accounts
are in your local, untracked `DEFAULTS.md`. Full container deployment: see the README ("Deploy to Docker Desktop").

## Tests

| Suite | Command | Notes |
| --- | --- | --- |
| Backend (default) | `cd backend && ./mvnw test` | Needs Docker (Testcontainers Postgres 16). Tests tagged `keycloak` and `slow` are excluded by `test.excluded.groups`. |
| Backend, real Keycloak | `set -a; source ../.env; set +a; ./mvnw test -Dtest.excluded.groups=none -Dgroups=keycloak -Dtest='*IT'` | Needs `scripts/gen-env.sh` (writes the `KC_IT_*` values to `.env`) and `docker compose up -d keycloak mailpit`. Skipped with a message when `KC_IT_*` is not set. |
| Backend, real ClamAV (EICAR) | `./mvnw test -Dtest.excluded.groups=keycloak -Dgroups=slow` | Pulls the ClamAV image and waits for signature download (minutes). |
| Frontend unit | `cd frontend && npm test` | Vitest + Testing Library. If the machine struggles, run `npx vitest run --maxWorkers=1`. |
| Frontend types and build | `npm run typecheck && npm run build` | |
| End-to-end | see README "End-to-end tests" (`npm run e2e`) | Playwright against the deployed stack; secrets come from `frontend/e2e/.env.local`, written by `scripts/gen-env.sh`. |

## Conventions enforced in review

- **One transition mechanism per aggregate.** RFI, addendum, clarification and vendor each have an `Action` enum with
  allowed from-states and a target, applied by one `apply(...)` method (`409` when invalid). The service takes a row lock
  first (RFI row lock first for anything RFI-related, vendor lock before RFI lock in response code), then writes an
  audit entry in the same transaction.
- **DTOs only** at the API boundary: controllers return records, never JPA entities; the full tax ID is never in a DTO.
- **Strict JSON** for any free-form JSON field: parse with `JsonInput.parse/parseObject` (size and depth bounds, no
  duplicate keys, no trailing tokens, no NUL).
- **NUL rejection:** U+0000 breaks Postgres text/jsonb; request bodies, query parameters and JSON are rejected with `400`
  by `NulRejectingModule`, `NulParameterFilter` and `JsonInput`. Do not bypass them with free-form `JsonNode` bodies.
- **`createSafeModel` for every SurveyJS `Model`** built from staff-authored JSON (`frontend/src/survey/safeSurvey.ts`);
  never `new Model(...)` directly.
- **Curated errors:** throw `ResponseStatusException` with a fixed, non-sensitive message; `ApiExceptionAdvice` renders
  `{status, error, message, path}`. Never put tax IDs, emails or tokens in messages or logs.
- **Hide, don't reveal:** vendor-facing lookups return `404` for anything the vendor may not see.
- **Files are scanned before they are stored:** validate, `UploadScanGate.requireClean`, then a short transaction that
  stores the file and registers `StorageCleanup` so a rollback removes it.
- **Jobs:** advisory-lock the whole run (`pg_try_advisory_xact_lock` with a unique constant key), process each item in
  its own `REQUIRES_NEW` transaction, make them idempotent, and log ids and exception class names only.
- **Clock injection:** take `java.time.Clock` as a dependency; never call `Instant.now()` in domain code. Tests pass a
  fixed or adjustable clock; jobs expose `run(Clock)`.
- **Events and mail:** publish a domain event in the transaction, add one `@TransactionalEventListener(AFTER_COMMIT)`
  method to `NotificationService` calling `dispatch(...)`, and one template in `EmailTemplates`. Listeners must never throw.
- **Security:** every endpoint has `@PreAuthorize`; ownership and state are checked again in the service.

## Adding an endpoint

1. Add the method to the controller of the package with `@PreAuthorize` listing the roles (use `CurrentUser me` to get the
   caller). Use request records with bean-validation annotations; return a DTO.
2. Put the logic in the service: lock the row, check ownership and state, change state through the `Action` table if it
   is a transition, `audit.record(...)`, publish an event if people must be told.
3. Add integration tests (extend `AbstractIntegrationTest`) covering the happy path, each role denial (`403`), hidden-data
   `404`s, and wrong-state `409`s.
4. Add the frontend call under `frontend/src/api/` and update [api-reference.md](api-reference.md) and, if roles or states
   change, [roles-and-permissions.md](roles-and-permissions.md) and [domain-model.md](domain-model.md).

## Adding a migration

- Files live in `backend/src/main/resources/db/migration/` named `V<next number>__<description>.sql` (currently the next is
  `V9`). Flyway applies them in order at startup; Hibernate only validates.
- Never edit a migration that has been deployed anywhere: add a new one. **Editing a migration in place is only allowed
  before the first deploy** of the project; after that, checksums would fail on every existing database.
- Backfill existing rows in the same migration (see V4, V7, V8 for examples) and add indexes for new query paths.
- Update the entity, then the ER diagram in [domain-model.md](domain-model.md) (`docs/diagrams/src/er-diagram.mmd`).

## Documentation and diagrams

Diagram sources are in `docs/diagrams/src/*.mmd` (Mermaid); PNG renders are in `docs/diagrams/`. After editing, run
`docs/verify-docs.sh` (checks links, images, diagram syntax when `mmdc` is installed, and scans for secret-looking strings).
Render a diagram with `mmdc -i docs/diagrams/src/<name>.mmd -o docs/diagrams/<name>.png -b white -s 2`.

## Troubleshooting

- **Backend does not start / stays "starting":** ClamAV or Keycloak is not healthy yet (`docker compose -p rfi-portal logs clamav keycloak`).
- **Missing crypto key or Keycloak secret at startup:** run `scripts/gen-env.sh`; for a local `spring-boot:run` also `set -a; source .env; set +a` (and `export DB_PASSWORD=$POSTGRES_PASSWORD`).
- **Backend refuses to start with scanning disabled:** `RFI_CLAMAV_ENABLED=false` needs profile `dev` or `test`, or `RFI_CLAMAV_ALLOW_DISABLED=true`.
- **Uploads return 503:** the scanner is unreachable or still downloading signatures; wait for ClamAV to be healthy.
- **Postgres authentication fails after regenerating `.env`:** the volume keeps the old password; restore the old `.env` or `docker compose down -v` (which also deletes the Keycloak data, see below).
- **Login redirect fails:** use `http://localhost:5173`, not `127.0.0.1`.
- **`401` from `/api/` with a valid login:** check backend logs and that `KEYCLOAK_ISSUER_URI` equals the token `iss` exactly; the SPA stops redirecting after one attempt per 30 s and shows an error.
- **Changed realm template or secrets have no effect:** Keycloak stores its data in the `keycloak` database of the Postgres container and imports the realm file only once. Run `scripts/gen-env.sh`, then `scripts/reset-keycloak.sh` (drops the Keycloak database and re-imports; users created since are lost), then recreate the backend if the client secret changed.
- **Upgrading an existing checkout:** run `scripts/gen-env.sh` (adds `KEYCLOAK_DB_PASSWORD`) before the next `docker compose up`; the first start runs Keycloak on an empty database, so users that existed only in the old embedded Keycloak database are gone (portal rows remain) and must be re-created.
- **Keycloak data survives `down`/`up` and `--force-recreate`:** it lives in the `pgdata` volume next to the portal database (separate database `keycloak`, role `keycloak`, created by the one-shot `keycloak-db-init` service). `down -v` deletes it.
- **Registration email does not arrive:** open Mailpit at http://localhost:8025; registration is asynchronous and the API always answers `202`, so check the backend log for the reason.
- **Registration returns 429:** at most 5 per hour per IP; restart the backend to reset the in-memory limiter (in Docker Desktop all clients share one IP).
- **Backend tests fail to start:** Docker must be running (Testcontainers).
- **Vitest hangs or is slow:** `npx vitest run --maxWorkers=1`.
