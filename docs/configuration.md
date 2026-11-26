# Configuration

No secret values appear in this document or anywhere under `docs/`. Variable **names** only; for the seeded dev accounts
see your local, untracked `DEFAULTS.md`. See also [development.md](development.md).

## Where configuration comes from

| Source | Used for |
| --- | --- |
| `backend/src/main/resources/application.yml` | All backend properties with defaults and environment overrides (`${ENV:default}`). |
| `backend/src/main/resources/application-dev.yml` | Spring profile `dev`: contains no secrets. `RFI_CRYPTO_KEY`, `KEYCLOAK_ADMIN_CLIENT_SECRET` and `DB_PASSWORD` must come from the environment: `set -a; source .env; set +a` (`DB_PASSWORD` equals `POSTGRES_PASSWORD`; add `export DB_PASSWORD=$POSTGRES_PASSWORD`) before `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`. Never activate it outside a developer machine. |
| `docker-compose.yml` `environment:` | Container values for `backend`, `keycloak`, `keycloak-db-init` (one-shot bootstrap of the Keycloak role and database), `postgres`, `clamav`. |
| `.env` (gitignored, written by `scripts/gen-env.sh`; template `.env.example`) | Compose substitution (all required except the last two): `POSTGRES_PASSWORD`, `RFI_CRYPTO_KEY`, `KEYCLOAK_DB_PASSWORD`, `KEYCLOAK_ADMIN_PASSWORD`, `KEYCLOAK_ADMIN_CLIENT_SECRET`; used by the generator for the realm seed and the tests: `RFI_SEED_PASSWORD`, `RFI_SEED_TOTP_RAW`, `RFI_SEED_TOTP_BASE32`, `KC_IT_*`; optional: `VITE_SURVEYJS_LICENSE_KEY`, `RFI_TRUSTED_PROXIES`. `scripts/gen-env.sh` only adds missing keys and never overwrites existing ones (`--rotate` regenerates all but the database password and crypto key). |
| `frontend/.env.example` / build args | Build-time `VITE_*` values baked into the SPA. |
| `keycloak/rfi-realm.template.json` | Realm structure (no users, placeholder for the backend client secret). `scripts/gen-env.sh` turns it into the gitignored `keycloak/generated/rfi-realm.json` (secrets plus the seeded accounts), which Keycloak imports on first start. |

## Backend properties

### Database, mail, web

| Property | Environment variable | Default | Meaning |
| --- | --- | --- | --- |
| `spring.datasource.url` | `DB_URL` | `jdbc:postgresql://localhost:5432/rfi` | JDBC URL. |
| `spring.datasource.username` | `DB_USER` | `rfi` | Database user. |
| `spring.datasource.password` | `DB_PASSWORD` | dev default (override outside dev) | Database password; compose passes `POSTGRES_PASSWORD`. |
| `spring.jpa.hibernate.ddl-auto` | - | `validate` | Schema is owned by Flyway. |
| `spring.flyway.enabled` | - | `true` | Run migrations at startup. |
| `spring.servlet.multipart.max-file-size` / `max-request-size` | - | 25MB / 26MB | Parser bounds; real limits (10 MB vendor docs, 25 MB attachments) are enforced in services with `400`. |
| `spring.mail.host` / `port` | `MAIL_HOST` / `MAIL_PORT` | `localhost` / `1025` | SMTP server. |
| SMTP timeouts | `MAIL_SMTP_CONNECTION_TIMEOUT_MS`, `MAIL_SMTP_TIMEOUT_MS`, `MAIL_SMTP_WRITE_TIMEOUT_MS` | 5000 / 10000 / 10000 | Keep a hung SMTP server from pinning workers. |
| `management.endpoints.web.exposure.include` | - | `health` | Only the health endpoint is exposed. |
| `server.forward-headers-strategy` | `SERVER_FORWARD_HEADERS_STRATEGY` | framework default (compose: `native`) | Needed behind a proxy so the client IP is right. |
| `server.tomcat.remoteip.internal-proxies` | `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` (compose reads `RFI_TRUSTED_PROXIES`) | compose: Docker bridge range `172.16.0.0/12` regex | Only these peers may set the client IP via `X-Forwarded-For`. |

### Security and Keycloak

| Property | Environment variable | Default | Meaning |
| --- | --- | --- | --- |
| `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `KEYCLOAK_ISSUER_URI` | `http://localhost:8180/realms/rfi` | Expected `iss` (the browser-facing URL). |
| `rfi.security.jwk-set-uri` | `KEYCLOAK_JWK_SET_URI` | empty (OIDC discovery at the issuer) | Where to fetch signing keys when the backend reaches Keycloak at another URL (containers: `http://keycloak:8080/realms/rfi/protocol/openid-connect/certs`). |
| `rfi.security.allowed-azp` | `RFI_ALLOWED_AZP` | `rfi-portal-spa` | Comma-separated OAuth clients whose tokens are accepted. |
| `rfi.cors.allowed-origins` | `RFI_CORS_ALLOWED_ORIGINS` | empty = origin of `rfi.public-base-url` | Allowed browser origins. |
| `rfi.public-base-url` | `RFI_PUBLIC_BASE_URL` | `http://localhost:5173` | Base of links in emails. |
| `keycloak.admin.base-url` | `KEYCLOAK_ADMIN_BASE_URL` | `http://localhost:8180` | Keycloak URL for the admin client (containers: `http://keycloak:8080`). |
| `keycloak.admin.realm` | `KEYCLOAK_ADMIN_REALM` | `rfi` | Realm. |
| `keycloak.admin.client-id` | `KEYCLOAK_ADMIN_CLIENT_ID` | `rfi-portal-backend` | Service-account client. |
| `keycloak.admin.client-secret` | `KEYCLOAK_ADMIN_CLIENT_SECRET` | none (required) | Service-account credential. |
| `rfi.crypto.key` | `RFI_CRYPTO_KEY` | none (required) | Base64 of 32 random bytes; AES key for the tax ID and the HMAC key for its hash. Changing it makes existing tax IDs unreadable. |

### Application behaviour

| Property | Environment variable | Default | Meaning |
| --- | --- | --- | --- |
| `rfi.export.max-rows` | `RFI_EXPORT_MAX_ROWS` | 5000 | Most submitted responses one export may hold (`409` beyond). |
| `rfi.notify.from` | `RFI_MAIL_FROM` | `no-reply@rfi-portal.local` | Sender address. |
| `rfi.notify.async` / `pool-size` / `queue-capacity` | - | true / 2 / 200 | Mail executor. |
| `rfi.registration.rate-limit.max-requests` / `window` | - | 5 / 1h | Per-IP limit on public registration. |
| `rfi.registration.async` / `pool-size` / `queue-capacity` | - | true / 2 / 50 | Registration executor. |
| `rfi.registration.orphan-min-age` | - | 24h | Age before a never-activated Keycloak vendor without local rows is replaced (must exceed the 24 h link lifespan). |
| `rfi.registration.resend-min-age` | - | 1m | Minimum age before a set-password mail is re-sent for a repeat registration. |
| `rfi.vendor.qualification-months` | - | 12 | Calendar months (UTC) a new qualification lasts when Legal gives no date. |
| `rfi.vendor.expiry-enabled` / `expiry-job-interval` | - | true / 6h | Expiry job. |
| `rfi.deadline.enabled` / `job-interval` | - | true / 60s | Deadline and reminder job. |
| `rfi.retention.enabled` / `job-interval` / `initial-delay` | - | true / 24h / 5m | Retention job. |
| `rfi.retention.rejected-vendor-documents-years` | - | 2 | Documents of rejected vendors are deleted after this. |
| `rfi.retention.closed-rfi-years` | - | 7 | Closed RFIs are flagged `purge_eligible` after this. |
| `rfi.retention.orphan-attachment-days` | - | 30 | Unreferenced response files are swept after this. |
| `rfi.storage.dir` | `RFI_STORAGE_DIR` | `./data/uploads` (container: `/data/uploads`) | Where uploaded files are stored. |
| `rfi.clamav.enabled` | `RFI_CLAMAV_ENABLED` | true | Virus scanning. `false` only with profile `dev` or `test`. |
| `rfi.clamav.allow-disabled` | `RFI_CLAMAV_ALLOW_DISABLED` | false | Deliberate override that lets the backend start without scanning outside dev/test. |
| `rfi.clamav.host` / `port` | `RFI_CLAMAV_HOST` / `RFI_CLAMAV_PORT` | `localhost` / 3310 | clamd address. |
| `rfi.clamav.max-stream-bytes` | - | 27262976 | Keep in step with clamd `StreamMaxLength` (26M in compose). |
| `rfi.clamav.total-timeout-ms` | - | 120000 | Whole-scan timeout. |

Compose-only variables: `POSTGRES_PASSWORD` (database password), `KEYCLOAK_DB_PASSWORD` (password of the Keycloak database role), `RFI_TRUSTED_PROXIES` (regex for trusted proxies),
`VITE_SURVEYJS_LICENSE_KEY` (frontend build arg).

ClamAV container: `CLAMD_CONF_StreamMaxLength=26M`, `MaxFileSize=26M`, `MaxScanSize=100M`, `AlertExceedsMax=yes` (an oversize
file is reported and rejected instead of passing as clean).

## Frontend build-time variables

Baked into the bundle at build time (rebuild the image after changing). Defaults match docker compose.

| Variable | Default | Meaning |
| --- | --- | --- |
| `VITE_KEYCLOAK_URL` | `http://localhost:8180` | Browser-facing Keycloak URL. Keep in sync with the CSP hosts in `frontend/nginx.conf` and `security-headers.inc`. |
| `VITE_KEYCLOAK_REALM` | `rfi` | Realm. |
| `VITE_KEYCLOAK_CLIENT_ID` | `rfi-portal-spa` | Public OIDC client. |
| `VITE_API_URL` | empty (same origin) | API base; empty relies on the Vite dev proxy or nginx `/api/`. |
| `VITE_SURVEYJS_LICENSE_KEY` | empty (trial mode) | SurveyJS license key. |

## Keycloak realm (`keycloak/rfi-realm.template.json`)

| Setting | Value |
| --- | --- |
| Realm / theme | `rfi` / login theme `firstrfp` |
| Realm roles | `sme_role`, `legal_role`, `vendor_role`, `admin_role` |
| Access token lifespan | 300 s |
| SSO session idle / max | 1800 s / 36000 s |
| Brute-force protection | on, temporary lockout after 5 failures, wait grows 60 s per failure up to 900 s |
| Password policy | `length(12) and notUsername` |
| OTP | TOTP, HmacSHA1, 6 digits, 30 s |
| Browser flow | `browser-role-otp`: username/password, then OTP required for `sme_role`, `legal_role`, `admin_role` (users with no authenticator must enrol); vendors skip OTP |
| Registration / verify email | self-registration in Keycloak off (vendors register through the portal); `verifyEmail` on; duplicate emails not allowed |
| SMTP | host `mailpit`, port 1025, no auth, no TLS |
| `sslRequired` | `none` (dev only; production must use `external` or `all`) |
| Client `rfi-portal-spa` | public, standard flow only, PKCE method S256, direct access grants off, redirect URI and web origin `http://localhost:5173` |
| Client `rfi-portal-backend` | confidential service account (client-secret authentication); realm-management roles `manage-users`, `view-users`, `view-realm` |
| Client `admin-cli` | direct grants off, standard flow off (also blocked by the backend's `azp` check) |

`--import-realm` only imports a realm that does not exist yet. Keycloak keeps its data in the `keycloak` database of the Postgres container, so the realm is imported once and then persists: edits of the template, or `scripts/gen-env.sh --rotate`, take effect only after `scripts/reset-keycloak.sh` (stops Keycloak, drops and recreates its database, restarts; users created since are lost).

| Variable (`.env`) | Used by | Meaning |
| --- | --- | --- |
| `KEYCLOAK_DB_PASSWORD` | `keycloak-db-init`, `keycloak` (`KC_DB_PASSWORD`) | Password of the Postgres role `keycloak` that owns database `keycloak`. Generated by `scripts/gen-env.sh` (32 random characters), never rotated by it. |

Compose sets `KC_DB=postgres`, `KC_DB_URL=jdbc:postgresql://postgres:5432/keycloak` and `KC_DB_USERNAME=keycloak` for the Keycloak service.
The generated file seeds dev users and credentials: never import it into a real environment.

## Dev versus container configuration

| Aspect | Local dev (host processes) | Container (`--profile app`) |
| --- | --- | --- |
| Backend start | `set -a; source .env; set +a`, then `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev` | image from `backend/Dockerfile`, env from compose |
| Secrets | from `.env` (sourced into the shell) | from `.env` via compose |
| Keycloak URL for tokens and admin API | `http://localhost:8180` for both | issuer `http://localhost:8180/...`, JWKS and admin API `http://keycloak:8080` |
| Frontend | `npm run dev` on 5173, `/api` proxied to `localhost:8080` | nginx on 5173 (host) serving the build, `/api/` proxied to `backend:8080` |
| Postgres, SMTP, ClamAV hosts | `localhost` defaults | service names `postgres`, `mailpit`, `clamav` |
| ClamAV | may be disabled with `RFI_CLAMAV_ENABLED=false` plus profile `dev` | always on, uploads wait for the scanner |
| Client IP for rate limiting | direct | nginx overwrites `X-Forwarded-For`; backend trusts the Docker bridge range only |
