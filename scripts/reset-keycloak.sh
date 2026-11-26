#!/usr/bin/env bash
# Resets Keycloak's stored data so the realm is imported again from the CURRENT keycloak/generated/rfi-realm.json.
#
# Keycloak keeps users, credentials and realm settings in the "keycloak" database of the Postgres container and imports the
# realm file only when the realm does not exist yet. Edits of the realm template or `scripts/gen-env.sh --rotate` therefore
# take effect only after this reset.
#
#   scripts/reset-keycloak.sh          asks for confirmation
#   scripts/reset-keycloak.sh --yes    no prompt
#
# WARNING: every user created in Keycloak since the first start (staff created on the admin page, registered vendors) and
# every changed password / authenticator is LOST. Only the seeded accounts of the realm file come back. The portal database
# (RFIs, responses, vendor profiles) is not touched. Only the keycloak service of the compose project "rfi-portal" is stopped.
set -euo pipefail
cd "$(dirname "$0")/.."

case "${1:-}" in
  "") CONFIRM=1 ;;
  --yes|-y) CONFIRM=0 ;;
  *) echo "usage: $0 [--yes]" >&2; exit 2 ;;
esac
[[ -f .env && -f keycloak/generated/rfi-realm.json ]] || { echo "run scripts/gen-env.sh first" >&2; exit 1; }
DC=(docker compose -p rfi-portal)

echo "WARNING: this deletes ALL Keycloak data (the 'keycloak' database): users created since the first start, changed"
echo "passwords and authenticators. The realm is re-imported from keycloak/generated/rfi-realm.json (seeded accounts only)."
echo "The portal database is not touched."
if [[ $CONFIRM -eq 1 ]]; then
  read -r -p "Type 'reset' to continue: " answer
  [[ "$answer" == "reset" ]] || { echo "aborted"; exit 1; }
fi

"${DC[@]}" up -d --wait postgres   # a stopped Postgres must not leave Keycloak stopped with a failed reset
"${DC[@]}" stop keycloak
"${DC[@]}" run --rm --no-deps -e KEYCLOAK_DB_RESET=1 keycloak-db-init
"${DC[@]}" up -d keycloak
echo "Keycloak is starting and re-importing the realm (about a minute). Check: docker compose -p rfi-portal ps keycloak"
echo "If the backend client secret changed, recreate the backend too: docker compose -p rfi-portal --profile app up -d --force-recreate backend"
