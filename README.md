# RFI Portal

Spring Boot backend (`backend/`), React frontend (`frontend/`, later), Keycloak, Postgres.

## Local environment

    docker compose up -d     # Postgres :5432, Keycloak :8180, Mailpit (SMTP 1025, UI http://localhost:8025)

Keycloak admin console: http://localhost:8180 (REDACTED/REDACTED), realm `rfi` imported from `keycloak/rfi-realm.json`.
Dev users (password `REDACTED`): `sme`, `legal`, `vendor`, `admin` (one per realm role).
Backend service-account client: `rfi-portal-backend` (dev secret `REDACTED-SECRET`).

## Backend

    cd backend
    ./mvnw test              # requires Docker (Testcontainers Postgres)
    ./mvnw spring-boot:run
