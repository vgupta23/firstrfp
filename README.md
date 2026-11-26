# FirstRFP: where buyers and suppliers meet

FirstRFP (the RFI Portal) lets buyers (SME and Legal staff) issue Requests for Information and lets vetted suppliers
(vendors) respond. Spring Boot backend (`backend/`), React frontend (`frontend/`), Keycloak, Postgres.

![Vendor dashboard](docs/ui-preview/app-vendor-dashboard-light.png)

## Features

- RFI lifecycle with Legal approval: DRAFT, LEGAL_REVIEW, APPROVED, PUBLISHED, CLOSED; unique numbers (`RFI-2026-0001`);
  what Legal approves is frozen and is exactly what vendors see.
- SurveyJS questionnaire builder plus a reusable question bank.
- Vendor self-registration, document-based vetting (NDA, credit check), qualification with expiry and renewal.
- Vendor responses with drafts, submit, withdraw, file attachments; CSV and Excel export for staff.
- Deadlines with automatic closing and reminders, addenda (Legal-approved) and a clarification Q&A.
- Keycloak login with MFA for internal roles, append-only audit log, ClamAV scanning of every upload, retention rules.

![RFI list (SME)](docs/ui-preview/app-sme-rfis-light.png)
![Vendor vetting queue (Legal)](docs/ui-preview/app-legal-vetting-light.png)

## Quick start

    scripts/gen-env.sh                                      # 1. generate .env with fresh random secrets
    docker compose -p rfi-portal --profile app up --build -d   # 2. start everything (first ClamAV boot takes minutes)
    open http://localhost:5173                              # 3. open the app

The generated accounts and how to sign in with them are in your local, untracked `DEFAULTS.md` (created by `scripts/gen-env.sh`).

## Architecture

```mermaid
flowchart TB
  browser["Browser"] -->|"127.0.0.1:5173"| fe["frontend: nginx + SPA"]
  browser -->|"127.0.0.1:8180"| kc["Keycloak 24"]
  fe -->|"/api/"| be["backend: Spring Boot"]
  be --> pg[("PostgreSQL 16")]
  be -->|"JWKS, admin API"| kc
  be -->|"scan uploads"| clam["ClamAV"]
  be -->|"SMTP"| mail["Mailpit"]
  kc -->|"SMTP"| mail
```

Detailed deployment diagram: [docs/diagrams/system-architecture.png](docs/diagrams/system-architecture.png).

## Documentation

Full index: [docs/README.md](docs/README.md).

- [Architecture and diagrams](docs/architecture.md)
- [Domain model and state machines](docs/domain-model.md)
- [Roles and permissions](docs/roles-and-permissions.md)
- [API reference](docs/api-reference.md)
- [Events, jobs and emails](docs/events-jobs-and-emails.md)
- [Configuration](docs/configuration.md)
- [Development guide](docs/development.md)

Contents of this README: Local environment, Keycloak theme, Deploy to Docker Desktop, Virus scanning, Backend, Frontend,
Security & operations.

## Local environment

    scripts/gen-env.sh       # once: random per-install secrets in .env, the realm import file, DEFAULTS.md
    docker compose up -d     # Postgres :5432, Keycloak :8180, Mailpit (SMTP 1025, UI http://localhost:8025), ClamAV :3310

No password, TOTP secret or client secret is committed. `scripts/gen-env.sh` (bash, python3, openssl) generates them per
install and never overwrites a value that already exists in `.env`. It also writes `keycloak/generated/rfi-realm.json`
(the realm import file: `keycloak/rfi-realm.template.json` plus the generated secrets and the seeded users), and a local,
untracked `DEFAULTS.md` that lists the generated accounts, the Keycloak admin console login and the authenticator secret.
Realm `rfi` has one user per realm role: `sme`, `legal`, `vendor`, `admin`. `sme`, `legal` and `admin` also need a
one-time code, see "Security & operations". `--import-realm` only imports a realm that does not exist yet: after
re-running the generator with changed secrets recreate the container (`docker compose up -d --force-recreate keycloak`).
The backend authenticates to Keycloak with the service-account client `rfi-portal-backend` (a generated secret in `.env`).
To run the backend from Maven: `set -a; source .env; set +a` first (it needs `RFI_CRYPTO_KEY`, `KEYCLOAK_ADMIN_CLIENT_SECRET`
and `DB_PASSWORD`, which is the `POSTGRES_PASSWORD` value), then `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`.

### Keycloak theme

The login pages (sign-in, one-time code, set/update password, verify email, TOTP enrolment, error and logout pages) use the
FirstRFP theme in `keycloak/themes/firstrfp/login/` (`realm.loginTheme = firstrfp`). It extends Keycloak 24's stock
`keycloak.v2` (PatternFly 5) theme with `resources/css/firstrfp.css` plus a logo, favicon and ridge background; the FreeMarker
templates are untouched. The colour tokens are copies of the SPA's `frontend/src/styles/theme.css` (a vitest test fails if
they drift). The login pages follow the **operating system's light/dark preference** (`prefers-color-scheme`): Keycloak is
another origin than the SPA, so the SPA's own toggle choice cannot be shared. No JavaScript, no remote fonts or images.

Editing: the directory is bind-mounted read-only into the container and `start-dev` disables theme caching, so a CSS edit
shows on a browser reload. Changing `theme.properties` or `messages/` also needs only a reload in dev; changing the realm
JSON (e.g. `loginTheme`) needs the container recreated: `docker compose -p rfi-portal --profile app up -d --force-recreate keycloak`
(re-imports the realm from the generated `keycloak/generated/rfi-realm.json`; seeded users return, users created since are lost). Only the email
templates are not themed (Keycloak's default emails are sent).

## Deploy to Docker Desktop

Runs the whole stack (Postgres, Keycloak, Mailpit, ClamAV, backend, frontend) in containers. **This is a DEV-grade
deployment, not production-ready** (see the end of this section).

Prerequisites: Docker Desktop (Compose v2) with about 6 GB of memory available (ClamAV alone is limited to 3 GB), and
`openssl` on the host for the script below. Free host ports: 5173, 8180, 8025, 1025, 5432, 3310. All published ports are bound to 127.0.0.1 only (reachable from this machine, not from the LAN): Mailpit and the Keycloak admin console must never be exposed to a network.

    scripts/gen-env.sh                                   # adds the missing secrets to .env (gitignored), writes the realm import file and DEFAULTS.md
    docker compose -p rfi-portal --profile app up --build -d

`docker compose up -d` without `--profile app` still starts only the infrastructure for local development.

| What | URL / port |
| --- | --- |
| The app (SPA + `/api/` proxied to the backend, same origin; 127.0.0.1 only) | http://localhost:5173 |
| Keycloak (admin console login in `DEFAULTS.md`; realm `rfi`; 127.0.0.1 only) | http://localhost:8180 |
| Mailpit web UI / SMTP (127.0.0.1 only) | http://localhost:8025 / 1025 |
| Postgres (127.0.0.1 only) | 5432 |
| ClamAV (127.0.0.1 only) | 3310 |
| Backend API | not published; reachable only through http://localhost:5173/api/ |

Seeded users: `vendor`, `sme`, `legal`, `admin` (generated password and authenticator secret: see your local, untracked
`DEFAULTS.md`, created by `scripts/gen-env.sh`). `sme`, `legal` and `admin` also need a TOTP code; `vendor` does not.

Rate limiting: nginx overwrites `X-Forwarded-For` with the connecting address (client-supplied values are never
forwarded) and the backend trusts forwarded headers only from the Docker bridge range (`RFI_TRUSTED_PROXIES`, default
`172.16.0.0/12`). Docker Desktop NATs host and LAN clients to one gateway IP, so in this dev deployment the per-IP limiter
(e.g. public vendor registration) behaves as one global bucket. It is in memory: restart the backend to reset it.

Registering a new vendor: use "Register" on the login page; the "set your password" email arrives in Mailpit
(http://localhost:8025), and its link points at Keycloak on http://localhost:8180.

How tokens work across the container network: the browser sees Keycloak at `http://localhost:8180` (`KC_HOSTNAME_URL`
with `KC_HOSTNAME_STRICT_BACKCHANNEL=false`, so the token `iss` is `http://localhost:8180/realms/rfi`), while the backend fetches signing keys from
`http://keycloak:8080` (`KEYCLOAK_JWK_SET_URI`) and still requires `iss` to equal `KEYCLOAK_ISSUER_URI`. The backend's
Keycloak admin client uses the internal URL (`KEYCLOAK_ADMIN_BASE_URL`).

**ClamAV first boot:** the signature database is downloaded on the first start, which takes several minutes (the
healthcheck allows 6 minutes). The backend waits for ClamAV to be healthy, so the first `up` can take that long to
finish; watch with `docker compose -p rfi-portal --profile app ps`. Later starts are fast (`clamdb` volume).

**SurveyJS runs in trial mode** (the Survey Creator shows a trial banner) because `VITE_SURVEYJS_LICENSE_KEY` is empty.
The key is baked into the frontend at build time; to use a permanent key:

    VITE_SURVEYJS_LICENSE_KEY=<your key> docker compose -p rfi-portal --profile app build frontend
    docker compose -p rfi-portal --profile app up -d frontend

(or put it in `.env`). The Content-Security-Policy in `frontend/nginx.conf` / `frontend/security-headers.inc` allows only
`'self'` scripts; the one relaxation is `style-src 'unsafe-inline'` (React and SurveyJS inline styles).

Stop and clean up:

    docker compose -p rfi-portal --profile app down        # keeps data (Postgres, uploads, ClamAV database)
    docker compose -p rfi-portal --profile app down -v     # also deletes all volumes (data loss)

Troubleshooting:
- `backend` stays "starting"/not created: ClamAV or Keycloak is not healthy yet; `docker compose -p rfi-portal logs clamav keycloak`.
- Backend exits with a missing crypto key or Keycloak secret, or `docker compose` says a variable is required: run `scripts/gen-env.sh` (it only adds missing values to an existing `.env`).
- Postgres auth fails after regenerating `.env`: the database volume keeps the old password; use `down -v` or restore the old `.env`.
- Login redirects fail: open the app as `http://localhost:5173` (the realm only allows that origin), not `127.0.0.1`.
- Changed `keycloak/rfi-realm.template.json` or the generated secrets: run `scripts/gen-env.sh`, then `docker compose -p rfi-portal --profile app up -d --force-recreate keycloak backend` (Keycloak keeps its realm in the container, so a recreate re-imports it).
- 401 from `/api/` with a valid login: check `docker compose -p rfi-portal logs backend` and that `KEYCLOAK_ISSUER_URI` matches the token `iss` exactly.
- Uploads return 503: ClamAV is not ready yet.

Not production-ready: seeded users with a shared generated password, plain http, a shared seeded TOTP secret, secrets in a
local `.env`, `start-dev` Keycloak with an embedded realm of seeds, and the application connecting to Postgres as
the database owner. A production deployment needs TLS everywhere, secrets from an external secret store, a proper
Keycloak hostname configuration (`start`, not `start-dev`) and a realm without seeded users or secrets, a non-owner
database role for the application (migrations under a separate role), a real SMTP provider instead of Mailpit, and
regenerated SPA redirect URIs/CSP hosts for the real domain.

## Virus scanning (ClamAV)

Every upload (vendor documents, RFI attachments, response attachments) is scanned with ClamAV (clamd `INSTREAM`) before
anything is stored. An infected file is rejected (400); if clamd cannot be reached the upload is rejected too (503, fail
closed). The backend reads `RFI_CLAMAV_HOST` (default `localhost`), `RFI_CLAMAV_PORT` (default `3310`) and
`RFI_CLAMAV_ENABLED` (default `true`).

The `clamav` container downloads the signature database on its first start, which **can take several minutes**
(`docker compose ps` shows `healthy` when it is ready; uploads return 503 until then). The database is kept in the
`clamdb` volume, so later starts are fast. For local development without ClamAV set `RFI_CLAMAV_ENABLED=false` together with the `dev` profile: the backend
then logs a WARN at startup and does not scan anything. Never do this in production.

## Backend

    cd backend
    ./mvnw test              # requires Docker (Testcontainers Postgres)
    SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run   # 'dev' profile supplies dev-only RFI_CRYPTO_KEY and Keycloak client secret
    ./mvnw test -Dtest.excluded.groups=none -Dgroups=keycloak   # real-Keycloak tests; needs docker compose up -d keycloak mailpit
    ./mvnw test -Dtest.excluded.groups=keycloak -Dgroups=slow           # real clamd with the EICAR string; pulls clamav/clamav:1.4.7 and waits for freshclam (minutes)

## Frontend

    cd frontend
    cp .env.example .env.local   # optional; defaults match docker compose
    npm install
    npm run dev                  # http://localhost:5173, proxies /api to :8080
    npm test                     # Vitest
    npm run typecheck && npm run build

Login is OIDC (PKCE) against Keycloak realm `rfi`, client `rfi-portal-spa`; tokens are kept in sessionStorage only. UI roles come from `GET /api/me`.

## End-to-end tests

Playwright (chromium only) drives the **deployed** stack through real browsers: real Keycloak login with TOTP, real ClamAV scanning, real Mailpit e-mails and the real deadline job.

Prerequisites: the full stack is running (`docker compose --profile app up -d`: SPA on :5173, Keycloak :8180, Mailpit :8025, ClamAV, backend), and the local env file exists:

    cd frontend
    ../scripts/gen-env.sh                # writes the gitignored e2e/.env.local (seed password, TOTP secret, URLs)
    npm install
    npm run e2e:install                  # downloads chromium (binaries are not committed)
    npm run e2e                          # whole suite; about 2 to 3 minutes (the deadline auto-close scenario waits for the 60 s backend job)

The seeded password and the TOTP secret are read only from `frontend/e2e/.env.local` (written by `scripts/gen-env.sh`) or real environment variables; the config fails with a clear message when one is missing. Passwords of users the tests create are random per run.

Scenarios: A public page and theme (`public.spec.ts`), B to G one serial vendor/RFI lifecycle (`lifecycle.spec.ts`: self-registration via the Mailpit link, vetting uploads and Legal qualification, authoring/return/approval/publish, response draft/submit/export/revise/withdraw, clarification and addendum, deadline auto-close), H admin (`admin.spec.ts`), I security checks (`security.spec.ts`). Any CSP violation or unhandled page error fails a test.

What it creates in the dev database (unique per run, nothing is cleaned up): 1 vendor (registered, qualified), 3 question-bank items, 2 RFIs (one published and answered, one auto-closed), 1 addendum, 1 clarification, 1 internal SME user (its set-password mail is never completed). It does not depend on a clean database.

Rate limit: the registration endpoint allows 5 requests per hour per client IP (in memory), and one run uses exactly one registration. After repeated runs you may get 429; restart only the backend container (`docker compose -p rfi-portal --profile app restart backend`) to reset the limiter. Debug aid: `E2E_RESUME=1 npm run e2e` reuses the vendor of the previous run (kept in the OS temp dir) and skips scenarios B and C.

TOTP codes cannot be reused, so each account logs in once per file and the suite waits for the next 30 s window when needed (the last used window is remembered in the OS temp dir).

Reports: `npx playwright show-report` opens `frontend/playwright-report/` (HTML; failure screenshots, traces on retry); raw output is in `frontend/test-results/`. Both are gitignored.

## Security & operations

### MFA (Keycloak)

The realm's browser flow is the custom `browser-role-otp` (a copy of the default flow). After username and password, users
holding `sme_role`, `legal_role` or `admin_role` must enter a TOTP code (TOTP, HmacSHA1, 6 digits, 30 s). Vendors
(`vendor_role`) are not forced to use OTP. A user with an internal role who has no authenticator yet is made to enrol one
at login (they are not let through). The OR over the three roles is built from three conditional subflows, each
requiring its own role and the absence of the earlier ones, so a user with several roles is asked once.
New internal users created by an admin (Users page) get the required actions `VERIFY_EMAIL`, `UPDATE_PASSWORD` and
`CONFIGURE_TOTP`, so they enrol an authenticator at first login.

**DEV ONLY:** the seeded `sme`, `legal` and `admin` users carry a pre-provisioned TOTP credential with one random secret
per install (generated by `scripts/gen-env.sh`; the base32 secret, `otpauth://` URIs and, when `qrencode` or the python
`qrcode` module is available, QR codes are in your local `DEFAULTS.md` and `local-defaults/`). Add it to an authenticator
app or generate codes with any TOTP tool such as `oathtool`. `vendor` has no authenticator. Never import the generated
realm file into a real environment: build a production realm without seeded users or credentials.

### Sessions, tokens, passwords

Browser SSO sessions are cookie-based: after the first login (with OTP) the Keycloak SSO cookie lets the SPA obtain new
tokens silently until the idle (30 min) or maximum (10 h) limit, without asking for OTP again. Changing a user's roles
or disabling them ends their sessions. Direct grants (password grant) are disabled for the realm's `admin-cli` and SPA
clients, because the direct-grant flow only asks for OTP when the user already has one and would bypass the browser
flow. As a second line of defence the API only accepts access tokens whose `azp` claim is in `rfi.security.allowed-azp`
(env `RFI_ALLOWED_AZP`, default `rfi-portal-spa`); tokens of `admin-cli`, service accounts or any other client are rejected.

Access token 5 min, SSO session idle 30 min, SSO session maximum 10 h. Brute-force detection is on (5 failures, then a
wait that grows by 60 s per failure up to 15 min). Realm password policy: `length(12) and notUsername`. The generated seed
password (20 random characters) satisfies it and is imported as a plain-text credential, which Keycloak hashes on import. `sslRequired` is `none` in the dev realm; production must use `external` (or
`all`) and terminate TLS in front of Keycloak and the API, which is a deployment concern.

### Security headers and CORS

Every API response carries `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`,
`X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`,
`Permissions-Policy: geolocation=(), microphone=(), camera=()` and `Cache-Control: no-cache, no-store, ...`
(a controller that sets its own cache headers keeps them). `Strict-Transport-Security` (1 year, includeSubDomains) is
sent only when the request is secure; behind a TLS-terminating proxy set `server.forward-headers-strategy=framework`
so Spring sees it as https.

CORS allows only `rfi.cors.allowed-origins` (env `RFI_CORS_ALLOWED_ORIGINS`, comma separated); empty means the origin of
`rfi.public-base-url` (`http://localhost:5173` in dev). Methods GET, POST, PUT, DELETE, OPTIONS; headers Authorization,
Content-Type, Accept; no credentials (the API uses bearer tokens, never cookies); preflight cache 1 h. Other origins get
no `Access-Control-Allow-Origin` header (403).

### Append-only audit log

`audit_log` rows cannot be updated, deleted or truncated: database triggers (migration V8) raise
`audit_log is append-only`. The table owner or a superuser can still disable the triggers, so in production run the
application with a non-owner database role that only has INSERT and SELECT on `audit_log` (and the DML it needs
elsewhere), and run Flyway migrations with a separate owner role.

### Retention

A daily job (`rfi.retention.enabled`, default true; `rfi.retention.job-interval`, default 24h; guarded by a Postgres
advisory lock so several instances do not overlap) applies:

- `rfi.retention.rejected-vendor-documents-years` (default 2): the vendor documents and response attachments of vendors
  rejected longer than that (measured from `vendors.rejected_at`) are deleted, rows and stored files; audit
  `RETENTION_DOCUMENTS_PURGED`. The vendor record itself is kept.
- `rfi.retention.closed-rfi-years` (default 7): closed RFIs older than that (from `closed_at`) are only flagged
  `purge_eligible = true` (audit `RETENTION_FLAGGED`). Nothing is deleted automatically in v1.
- `rfi.retention.orphan-attachment-days` (default 30): response attachments older than that which neither the draft nor
  the submitted answers of the uploader's response refer to (`attachment:<id>`) are deleted (audit `ATTACHMENT_SWEPT`).

### Virus scanning is required

ClamAV must run in every real environment. With `RFI_CLAMAV_ENABLED=false` the backend refuses to start unless the active
Spring profile is `dev` or `test`, or `RFI_CLAMAV_ALLOW_DISABLED=true` is set explicitly (a deliberate, logged decision).

## License

This project is released under the [MIT License](LICENSE).

The license covers this repository's own code and documentation. Third-party dependencies keep their own licenses. In particular, SurveyJS Survey Creator (the form designer) is commercial software: it runs here in trial mode, and production use needs a SurveyJS license. Its license key is supplied at build time (see "Deploy to Docker Desktop") and must never be committed.
