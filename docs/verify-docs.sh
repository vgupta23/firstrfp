#!/usr/bin/env bash
# Checks the documentation: relative links, images, Mermaid syntax (if mmdc is installed), secret-looking strings.
set -u
cd "$(dirname "$0")/.."
fail=0
err() { echo "FAIL: $*"; fail=1; }

# 1. relative links and images in docs/*.md and README.md
for f in docs/*.md README.md; do
  dir=$(dirname "$f")
  grep -oE '\]\(([^)#]+)(#[^)]*)?\)' "$f" | sed -E 's/^\]\(([^)#]+).*/\1/' | while read -r target; do
    case "$target" in http*|mailto:*) continue;; esac
    [ -e "$dir/$target" ] || echo "FAIL: $f links to missing $target"
  done
done > /tmp/verify-docs-links.$$ 
if [ -s /tmp/verify-docs-links.$$ ]; then cat /tmp/verify-docs-links.$$; fail=1; fi
rm -f /tmp/verify-docs-links.$$

# 2. Mermaid sources render
if command -v mmdc >/dev/null 2>&1; then
  tmp=$(mktemp -d)
  for m in docs/diagrams/src/*.mmd; do
    mmdc -i "$m" -o "$tmp/out.svg" ${MMDC_ARGS:-} >/dev/null 2>"$tmp/err" || { err "mermaid does not render: $m"; head -3 "$tmp/err"; }
  done
  rm -rf "$tmp"
else
  echo "SKIP: mmdc not on PATH, Mermaid sources not rendered"
fi

# 3. embedded blocks match their sources
for m in docs/diagrams/src/*.mmd; do
  grep -qF -- "$(head -2 "$m" | tail -1)" docs/*.md || err "no document embeds $m"
done

# 4. secret-looking strings (docs/superpowers is history and excluded)
hits=$(grep -rInE --exclude-dir=superpowers --exclude='*.png' --exclude=verify-docs.sh \
  -e 'secret[[:space:]]*[:=][[:space:]]*[^[:space:]]{8,}' -e '[A-Z2-7]{24,}' docs || true)
[ -z "$hits" ] || { err "secret-looking strings:"; echo "$hits"; }

# 5. forbidden dev-default literals anywhere in the tracked docs (built from fragments so this file does not contain them)
forbidden=("dev-""backend""-secret" "rfiDev""Totp""Secret" "OJTGSRDF""OZKG65DQ""KNSWG4TF""OQYDAMBR" "KEYCLOAK_ADMIN""_PASSWORD: ""admin" "admin""/""admin")
for lit in "${forbidden[@]}"; do
  hits=$(grep -rIlF -e "$lit" docs README.md frontend/e2e 2>/dev/null || true)
  [ -z "$hits" ] || { err "forbidden literal in: $hits"; }
done

[ $fail -eq 0 ] && echo "docs OK" || exit 1
