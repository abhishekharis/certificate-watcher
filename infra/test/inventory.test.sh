#!/usr/bin/env bash
# inventory.sh must exit 1 (and name the leftover) when billable resources remain, 0 when nothing does.
set -u
HERE=$(cd "$(dirname "$0")" && pwd); INFRA=$(cd "$HERE/.." && pwd)
FAILED=0
pass() { echo "ok   - $1"; }; fail() { echo "FAIL - $1"; FAILED=1; }
expect() { local d=$1; shift; if "$@" >/dev/null 2>&1; then pass "$d"; else fail "$d"; fi; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
mkdir "$TMP/bin"; cp "$INFRA/config.env.example" "$TMP/config.env"; : > "$TMP/state"
cat > "$TMP/bin/aws" <<'STUB'
#!/usr/bin/env bash
case "$1 $2" in
  "sts get-caller-identity") [ -n "${STS_FAILS:-}" ] && { echo "ExpiredToken" >&2; exit 255; }; echo 123456789012 ;;
  "rds describe-db-instances")
    [ -n "${DENY_RDS:-}" ] && { echo "An error occurred (AccessDeniedException)" >&2; exit 254; }
    [ -n "${LEFTOVER_RDS:-}" ] && echo certwatcher-db ;;
  "ssm describe-parameters") [ -n "${LEFTOVER_SSM:-}" ] && echo /certwatcher/jwt-secret ;;
  "cloudfront list-distributions") echo None ;;
  "ecr describe-repositories") echo "An error occurred (RepositoryNotFoundException)" >&2; exit 254 ;;
esac
exit 0
STUB
chmod +x "$TMP/bin/aws"
run_inv() { CONFIG_FILE="$TMP/config.env" STATE_FILE="$TMP/state" PATH="$TMP/bin:$PATH" bash "$INFRA/inventory.sh" > "$TMP/out.txt" 2>&1; echo $?; }

rc=$(run_inv); expect "nothing left: exits 0" test "$rc" -eq 0
rc=$(LEFTOVER_RDS=1 run_inv); expect "a database left: exits 1" test "$rc" -eq 1
expect "a database left: names it" grep -q certwatcher-db "$TMP/out.txt"
rc=$(LEFTOVER_SSM=1 run_inv); expect "only free leftovers (SSM parameter): still exits 0" test "$rc" -eq 0
expect "only free leftovers: still reported" grep -q "/certwatcher/jwt-secret" "$TMP/out.txt"
rc=$(STS_FAILS=1 run_inv); expect "credentials that do not work: exits 2, never a false 'clean'" test "$rc" -eq 2
rc=$(DENY_RDS=1 run_inv); expect "an AWS call that is denied: exits 2 (unknown), not 0" test "$rc" -eq 2
expect "an unknown category is reported as UNKNOWN" grep -q UNKNOWN "$TMP/out.txt"
rc=$(DENY_RDS=1 LEFTOVER_SSM=1 run_inv); expect "ECR 'not found' still counts as none (exit stays 2 only because of RDS)" test "$rc" -eq 2
exit $FAILED
