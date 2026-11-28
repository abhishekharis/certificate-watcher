#!/usr/bin/env bash
# Tests deploy/run-backend.sh with stubbed aws/docker/curl/sleep, so nothing real is touched.
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
SCRIPT="$HERE/../run-backend.sh"
FAILED=0
ECR=123456789012.dkr.ecr.us-east-1.amazonaws.com/certwatcher-backend

pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; FAILED=1; }
expect() { # expect "<description>" <command...>
  local desc=$1; shift
  if "$@" >/dev/null 2>&1; then pass "$desc"; else fail "$desc"; fi
}

new_sandbox() {
  TMP=$(mktemp -d)
  mkdir "$TMP/bin"
  LOG="$TMP/calls.log"; : > "$LOG"
  cat > "$TMP/bin/aws" <<'STUB'
#!/usr/bin/env bash
echo "aws $*" >> "$CALL_LOG"
if [ "$1 $2" = "ssm get-parameter" ]; then
  name=""
  while [ $# -gt 0 ]; do [ "$1" = "--name" ] && name=$2; shift; done
  case "$name" in
    /certwatcher/image-tag) [ "${NO_PREVIOUS:-}" = 1 ] && exit 254; echo oldtag ;;
    /certwatcher/db-host) echo db.example.internal ;;
    /certwatcher/admin-email) echo admin@example.com ;;
    *) echo "SUPERSECRET-${name##*/}" ;;
  esac
elif [ "$1 $2" = "ecr get-login-password" ]; then
  echo ecrpass
fi
exit 0
STUB
  cat > "$TMP/bin/docker" <<'STUB'
#!/usr/bin/env bash
echo "docker $*" >> "$CALL_LOG"
[ "$1" = login ] && cat > /dev/null
[ "$1" = pull ] && case "$2" in *no-such-tag) exit 1 ;; esac
exit 0
STUB
  cat > "$TMP/bin/curl" <<'STUB'
#!/usr/bin/env bash
echo "curl $*" >> "$CALL_LOG"
[ "${CURL_MODE:-up}" = up ] && { echo '{"status":"UP"}'; exit 0; }
exit 22
STUB
  printf '#!/usr/bin/env bash\nexit 0\n' > "$TMP/bin/sleep"
  chmod +x "$TMP/bin/"*
}

run_script() { # run_script <curl-mode> [args...]; output in $TMP/out, exit code in $RC
  local mode=$1; shift
  PATH="$TMP/bin:$PATH" CALL_LOG="$LOG" CURL_MODE=$mode ECR_REPO_URI=$ECR AWS_REGION=us-east-1 \
    DEPLOY_ENV=/nonexistent bash "$SCRIPT" "$@" > "$TMP/out" 2>&1
  RC=$?
}

# (a) healthy release
new_sandbox; run_script up newtag
expect "healthy: exits 0" test "$RC" -eq 0
expect "healthy: runs the new image" grep -q "docker run .*$ECR:newtag" "$LOG"
expect "healthy: records image-tag" grep -q "put-parameter --name /certwatcher/image-tag --value newtag" "$LOG"
expect "healthy: records the previous tag" grep -q "put-parameter --name /certwatcher/image-tag-previous --value oldtag" "$LOG"

# (b) unhealthy release rolls back
new_sandbox; run_script down newtag
expect "unhealthy: exits non-zero" test "$RC" -ne 0
NEW_LINE=$(grep -n "docker run .*$ECR:newtag" "$LOG" | head -1 | cut -d: -f1)
OLD_LINE=$(grep -n "docker run .*$ECR:oldtag" "$LOG" | head -1 | cut -d: -f1)
expect "unhealthy: starts the new image first" test -n "$NEW_LINE"
expect "unhealthy: then restarts the previous image" test -n "$OLD_LINE" -a "${OLD_LINE:-0}" -gt "${NEW_LINE:-999}"
expect "unhealthy: does not record the failed tag" bash -c "! grep -q 'put-parameter --name /certwatcher/image-tag --value newtag' '$LOG'"

# (c) secrets never printed or put on a command line
new_sandbox; run_script up newtag
expect "secrets: not in script output" bash -c "! grep -q SUPERSECRET '$TMP/out'"
expect "secrets: not in any command line" bash -c "! grep -q SUPERSECRET '$LOG'"

# (d) usage
new_sandbox; run_script up
expect "usage: exits 2" test "$RC" -eq 2
expect "usage: says how to call it" grep -qi usage "$TMP/out"

# (e) a tag that cannot be pulled leaves the running container alone
new_sandbox; run_script up no-such-tag
expect "bad tag: exits non-zero" test "$RC" -ne 0
expect "bad tag: never starts or removes a container" bash -c "! grep -qE 'docker (run|rm)' '$LOG'"

# (f) first ever deploy that is unhealthy: nothing to roll back to, failed container removed
new_sandbox; NO_PREVIOUS=1 run_script down newtag
expect "first deploy unhealthy: exits non-zero" test "$RC" -ne 0
expect "first deploy unhealthy: removes the failed container" grep -q "docker rm -f certwatcher" "$LOG"
expect "first deploy unhealthy: starts no old image" bash -c "! grep -q 'oldtag' '$LOG'"

exit $FAILED
