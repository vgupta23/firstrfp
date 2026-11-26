-- Idempotent bootstrap of the Keycloak role and database (run by the one-shot compose service keycloak-db-init).
-- The password comes from the container environment and is never echoed (psql runs with -q, no ECHO).
-- KEYCLOAK_DB_RESET=1 is passed ONLY by scripts/reset-keycloak.sh (docker compose run -e); it is deliberately not in docker-compose.yml
\set reset `echo "${KEYCLOAK_DB_RESET:-0}"`
\set kcpw `printenv KEYCLOAK_DB_PASSWORD`

-- scripts/reset-keycloak.sh only: forget everything Keycloak stored (Keycloak must be stopped)
\if :reset
  DROP DATABASE IF EXISTS keycloak WITH (FORCE);
\endif

-- role: create when missing, otherwise just (re)set the password
SELECT format(
  CASE WHEN EXISTS (SELECT FROM pg_roles WHERE rolname = 'keycloak')
       THEN 'ALTER ROLE keycloak WITH LOGIN PASSWORD %L'
       ELSE 'CREATE ROLE keycloak WITH LOGIN PASSWORD %L' END,
  :'kcpw') \gexec

-- database: create when missing
SELECT 'CREATE DATABASE keycloak OWNER keycloak'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'keycloak') \gexec

-- least privilege for the keycloak database: nobody else may connect to it (the rfi application user is not affected).
-- Note: the keycloak role still holds PostgreSQL's default PUBLIC connect right on the portal database "rfi", but it owns nothing
-- there and has no table privileges. Revoking that default would need REVOKE ... FROM PUBLIC plus explicit grants to the app user.
REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE keycloak TO keycloak;
