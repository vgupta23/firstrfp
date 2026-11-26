-- Idempotent bootstrap of the Keycloak role and database (run by the one-shot compose service keycloak-db-init).
-- The password comes from the container environment and is never echoed (psql runs with -q, no ECHO).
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
