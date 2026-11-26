#!/usr/bin/env bash
# Writes ./.env with fresh random secrets for the docker compose "app" profile. Refuses to overwrite (use --force).
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -f .env && "${1:-}" != "--force" ]]; then
  echo ".env already exists; keeping it (pass --force to regenerate; a new POSTGRES_PASSWORD will not match an existing pgdata volume)" >&2
  exit 0
fi
umask 077
cat > .env <<ENV
POSTGRES_PASSWORD=$(openssl rand -hex 24)
RFI_CRYPTO_KEY=$(openssl rand -base64 32)
# DEV ONLY: the realm file fixes this secret for the rfi-portal-backend client
KEYCLOAK_ADMIN_CLIENT_SECRET=REDACTED-SECRET
VITE_SURVEYJS_LICENSE_KEY=
ENV
echo "wrote .env"
