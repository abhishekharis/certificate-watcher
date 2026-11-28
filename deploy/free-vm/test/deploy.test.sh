#!/usr/bin/env bash
# Tests deploy.sh with a stubbed `docker`, so nothing real runs.
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
SCRIPT="$HERE/../deploy.sh"
FAILED=0
pass() { echo "ok   - $1"; }; fail() { echo "FAIL - $1"; FAILED=1; }
expect() { local d=$1; shift; if "$@" >/dev/null 2>&1; then pass "$d"; else fail "$d"; fi; }

new_sandbox() {
  TMP=$(mktemp -d); mkdir "$TMP/bin" "$TMP/deploy"; LOG="$TMP/calls.log"; : > "$LOG"
  : > "$TMP/deploy/.env"; : > "$TMP/deploy/docker-compose.prod.yml"
  cat > "$TMP/bin/docker" <<'STUB'
#!/usr/bin/env bash
echo "TAG=${TAG:-} docker $*" >> "$CALL_LOG"
case " $* " in
  *" pull "*) [ "${PULL_FAILS:-}" = 1 ] && exit 1 ;;
  *" exec "*) [ "${HEALTH:-up}" = up ] && echo '{"status":"UP"}' || exit 1 ;;
esac
exit 0
STUB
  printf '#!/usr/bin/env bash\nexit 0\n' > "$TMP/bin/sleep"; chmod +x "$TMP/bin/"*
}
run_script() { # run_script <args...>; output in $TMP/out, exit code in $RC
  PATH="$TMP/bin:$PATH" CALL_LOG="$LOG" DEPLOY_DIR="$TMP/deploy" bash "$SCRIPT" "$@" > "$TMP/out" 2>&1; RC=$?
}

new_sandbox; echo -n oldtag > "$TMP/deploy/.tag"; run_script newtag
expect "healthy: exits 0" test "$RC" -eq 0
expect "healthy: brings the new tag up" grep -q "TAG=newtag docker compose .* up -d" "$LOG"
expect "healthy: records the tag" test "$(cat "$TMP/deploy/.tag")" = newtag

new_sandbox; echo -n oldtag > "$TMP/deploy/.tag"; HEALTH=down run_script newtag
expect "unhealthy: exits non-zero" test "$RC" -ne 0
NEW=$(grep -n "TAG=newtag docker compose .* up -d" "$LOG" | head -1 | cut -d: -f1)
OLD=$(grep -n "TAG=oldtag docker compose .* up -d" "$LOG" | head -1 | cut -d: -f1)
expect "unhealthy: restarts the previous tag after the new one" test -n "$NEW" -a "${OLD:-0}" -gt "${NEW:-999}"
expect "unhealthy: keeps the previous tag on record" test "$(cat "$TMP/deploy/.tag")" = oldtag

new_sandbox; echo -n oldtag > "$TMP/deploy/.tag"; PULL_FAILS=1 run_script badtag
expect "bad tag: exits non-zero" test "$RC" -ne 0
expect "bad tag: never restarts anything" bash -c "! grep -q ' up -d' '$LOG'"

new_sandbox; HEALTH=down run_script firsttag
expect "failed first deploy: exits non-zero" test "$RC" -ne 0
expect "failed first deploy: takes the broken stack down instead of leaving it running" grep -q "docker compose .* down" "$LOG"

new_sandbox; run_script newtag
expect "old images are pruned, not just dangling ones" grep -q "image prune -af" "$LOG"

new_sandbox; run_script
expect "usage: exits 2" test "$RC" -eq 2
exit $FAILED
