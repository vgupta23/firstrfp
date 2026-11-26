# RFI Portal

Spring Boot backend (`backend/`), React frontend (`frontend/`), Keycloak, Postgres.

## Local environment

    docker compose up -d     # Postgres :5432, Keycloak :8180, Mailpit (SMTP 1025, UI http://localhost:8025), ClamAV :3310

Keycloak admin console: http://localhost:8180 (REDACTED/REDACTED), realm `rfi` imported from `keycloak/rfi-realm.json`.
Dev users (password `REDACTED`): `sme`, `legal`, `vendor`, `admin` (one per realm role).
Backend service-account client: `rfi-portal-backend` (dev secret `REDACTED-SECRET`).

## Virus scanning (ClamAV)

Every upload (vendor documents, RFI attachments, response attachments) is scanned with ClamAV (clamd `INSTREAM`) before
anything is stored. An infected file is rejected (400); if clamd cannot be reached the upload is rejected too (503, fail
closed). The backend reads `RFI_CLAMAV_HOST` (default `localhost`), `RFI_CLAMAV_PORT` (default `3310`) and
`RFI_CLAMAV_ENABLED` (default `true`).

The `clamav` container downloads the signature database on its first start, which **can take several minutes**
(`docker compose ps` shows `healthy` when it is ready; uploads return 503 until then). The database is kept in the
`clamdb` volume, so later starts are fast. For local development without ClamAV set `RFI_CLAMAV_ENABLED=false`: the backend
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
