# RFI Portal

Spring Boot backend (`backend/`), React frontend (`frontend/`), Keycloak, Postgres.

## Local environment

    docker compose up -d     # Postgres :5432, Keycloak :8180, Mailpit (SMTP 1025, UI http://localhost:8025), ClamAV :3310

Keycloak admin console: http://localhost:8180 (REDACTED/REDACTED), realm `rfi` imported from `keycloak/rfi-realm.json`.
Dev users (password `REDACTED`): `sme`, `legal`, `vendor`, `admin` (one per realm role). `sme`, `legal` and `admin` also
need a one-time code, see "Security & operations". `--import-realm` only imports a realm that does not exist yet: after
changing `keycloak/rfi-realm.json` recreate the container (`docker compose rm -sf keycloak && docker compose up -d keycloak`).
Backend service-account client: `rfi-portal-backend` (dev secret `REDACTED-SECRET`).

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

## Security & operations

### MFA (Keycloak)

The realm's browser flow is the custom `browser-role-otp` (a copy of the default flow). After username and password, users
holding `sme_role`, `legal_role` or `admin_role` must enter a TOTP code (TOTP, HmacSHA1, 6 digits, 30 s). Vendors
(`vendor_role`) are not forced to use OTP. A user with an internal role who has no authenticator yet is made to enrol one
at login (they are not let through). The OR over the three roles is built from three conditional subflows, each
requiring its own role and the absence of the earlier ones, so a user with several roles is asked once.
New internal users created by an admin (Users page) get the required actions `VERIFY_EMAIL`, `UPDATE_PASSWORD` and
`CONFIGURE_TOTP`, so they enrol an authenticator at first login.

**DEV ONLY:** the seeded `sme`, `legal` and `admin` users carry a pre-provisioned TOTP credential with a fixed, public
secret. Base32 secret for an authenticator app: `REDACTED-SECRET` (the raw secret stored in the realm is
`REDACTED-SECRET`). Generate a code with
any TOTP tool, for example `oathtool --totp -b REDACTED-SECRET`. Never import this realm file into a real
environment: build a production realm without seeded users or credentials.

### Sessions, tokens, passwords

Browser SSO sessions are cookie-based: after the first login (with OTP) the Keycloak SSO cookie lets the SPA obtain new
tokens silently until the idle (30 min) or maximum (10 h) limit, without asking for OTP again. Changing a user's roles
or disabling them ends their sessions. Direct grants (password grant) are disabled for the realm's `admin-cli` and SPA
clients, because the direct-grant flow only asks for OTP when the user already has one and would bypass the browser
flow. As a second line of defence the API only accepts access tokens whose `azp` claim is in `rfi.security.allowed-azp`
(env `RFI_ALLOWED_AZP`, default `rfi-portal-spa`); tokens of `admin-cli`, service accounts or any other client are rejected.

Access token 5 min, SSO session idle 30 min, SSO session maximum 10 h. Brute-force detection is on (5 failures, then a
wait that grows by 60 s per failure up to 15 min). Realm password policy: `length(12) and notUsername`. The dev seed
password `REDACTED` does not satisfy it: the seed users are imported with a pre-computed hash (Keycloak applies the
policy to plain-text import passwords and would refuse to import), so they work, but anyone who changes a password
must choose one of at least 12 characters. `sslRequired` is `none` in the dev realm; production must use `external` (or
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
