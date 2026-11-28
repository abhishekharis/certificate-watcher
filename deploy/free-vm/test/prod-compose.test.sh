#!/usr/bin/env bash
# Starts the production stack locally (Caddy on https://localhost:8443 with its own local CA) and checks health, login,
# SPA/API routing, a real domain check, and that the three containers fit the 1 GB VM's memory budget (< 700 MiB).
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
COMPOSE="$HERE/../docker-compose.prod.yml"
FAILED=0
pass() { echo "ok   - $1"; }; fail() { echo "FAIL - $1"; FAILED=1; }
expect() { local d=$1; shift; if "$@" >/dev/null 2>&1; then pass "$d"; else fail "$d"; fi; }

TMP=$(mktemp -d)
ADMIN_PW=$(openssl rand -hex 8)
cat > "$TMP/.env" <<ENV
DOMAIN=localhost
TAG=localtest
HTTP_PORT=8081
HTTPS_PORT=8443
DB_PASSWORD=$(openssl rand -hex 12)
APP_JWT_SECRET=$(openssl rand -hex 32)
APP_ADMIN_EMAIL=admin@example.com
APP_ADMIN_PASSWORD=$ADMIN_PW
APP_ALERT_FROM=certwatcher@example.com
MAIL_HOST=localhost
MAIL_PORT=1
ENV
DC=(docker compose -p certwatcher-prodtest -f "$COMPOSE" --env-file "$TMP/.env")
cleanup() { "${DC[@]}" down -v >/dev/null 2>&1; rm -rf "$TMP"; }
trap cleanup EXIT

BASE=https://localhost:8443
if ! "${DC[@]}" up -d --build > "$TMP/up.log" 2>&1; then fail "stack starts"; tail -5 "$TMP/up.log"; exit 1; fi
pass "stack starts"

healthy=""
for _ in $(seq 1 60); do
  if curl -ksf "$BASE/actuator/health" | grep -q '"status":"UP"'; then healthy=1; break; fi
  sleep 3
done
expect "health is UP through Caddy over HTTPS" test -n "$healthy"

code=$(curl -ks -o /dev/null -w '%{http_code}' "$BASE/api/domains")
expect "API without a token is 401" test "$code" = 401
expect "a deep link serves the single-page app" bash -c "curl -ks '$BASE/some/deep/link' | grep -q 'Certificate Watcher'"

TOKEN=$(curl -ks -H 'Content-Type: application/json' -d "{\"email\":\"admin@example.com\",\"password\":\"$ADMIN_PW\"}" "$BASE/api/auth/login" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
expect "login returns a token" test -n "$TOKEN"

headers=$(curl -ks -D - -o /dev/null -X DELETE -H "Authorization: Bearer $TOKEN" "$BASE/api/domains/99999999")
expect "an API 404 stays a JSON 404 (not the SPA page)" bash -c "echo '$headers' | grep -q ' 404' && echo '$headers' | grep -qi 'content-type: application/.*json'"

# One real check so the memory figure is measured under a little load (needs internet; a failed lookup is only a warning).
added=$(curl -ks -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{"hostname":"example.com"}' "$BASE/api/domains")
if [ "$added" = 201 ]; then
  for _ in $(seq 1 30); do
    curl -ks -H "Authorization: Bearer $TOKEN" "$BASE/api/domains" | grep -q '"status":"PENDING"' || break
    sleep 2
  done
  pass "a domain was added and checked"
else
  echo "warn - could not add example.com (HTTP $added); memory measured without a check"
fi

total=$(docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $("${DC[@]}" ps -q) | python3 -c '
import re, sys
units = {"b": 1/1048576, "kib": 1/1024, "mib": 1, "gib": 1024, "kb": 1/1024, "mb": 1, "gb": 1024}
total = 0.0
for line in sys.stdin:
    used = line.split()[1]
    m = re.match(r"([0-9.]+)([A-Za-z]+)", used)
    total += float(m.group(1)) * units[m.group(2).lower()]
print(int(total))')
echo "info - containers use ${total} MiB in total"
expect "total container memory is under 700 MiB" test "${total:-9999}" -lt 700
exit $FAILED
