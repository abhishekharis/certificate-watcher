#!/usr/bin/env bash
# Checks 99-teardown.sh in dry-run mode: what it prints, in what order, and that it survives missing state.
set -u
HERE=$(cd "$(dirname "$0")" && pwd); INFRA=$(cd "$HERE/.." && pwd)
FAILED=0
pass() { echo "ok   - $1"; }; fail() { echo "FAIL - $1"; FAILED=1; }
expect() { local d=$1; shift; if "$@" >/dev/null 2>&1; then pass "$d"; else fail "$d"; fi; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
mkdir "$TMP/bin"; cp "$INFRA/config.env.example" "$TMP/config.env"
printf '#!/usr/bin/env bash\necho "aws $*" >> "$CALL_LOG"\nexit 255\n' > "$TMP/bin/aws"; chmod +x "$TMP/bin/aws"
cat > "$TMP/full.state" <<'STATE'
ACCOUNT_ID=123456789012
SG_EC2=sg-ec2
SG_RDS=sg-rds
INSTANCE_ID=i-0abc
EIP_ALLOC_ID=eipalloc-0abc
OAC_ID=OAC123
S3_BUCKET=certwatcher-frontend-123456789012
CF_DISTRIBUTION_ID=EDIST123
STATE
: > "$TMP/empty.state"; echo "ACCOUNT_ID=123456789012" > "$TMP/empty.state"

run_teardown() { # run_teardown <state-file> <out-file>
  CONFIG_FILE="$TMP/config.env" STATE_FILE="$1" DRY_RUN=1 ASSUME_YES=1 CALL_LOG="$TMP/calls.log" PATH="$TMP/bin:$PATH" \
    bash "$INFRA/99-teardown.sh" > "$2" 2>&1 < /dev/null
}
line_of() { grep -n -- "$1" "$2" | head -1 | cut -d: -f1; }

run_teardown "$TMP/full.state" "$TMP/out.txt"; rc=$?
expect "teardown with full state exits 0" test $rc -eq 0
for verb in update-distribution delete-distribution terminate-instances release-address delete-db-instance delete-security-group delete-parameters delete-repository; do
  expect "prints $verb" grep -q -- "$verb" "$TMP/out.txt"
done
O="$TMP/out.txt"
expect "distribution is deleted only after it is waited on" test "$(line_of 'wait distribution-deployed' $O)" -lt "$(line_of 'delete-distribution' $O)"
expect "distribution is disabled before it is waited on" test "$(line_of 'update-distribution' $O)" -lt "$(line_of 'wait distribution-deployed' $O)"
expect "instance is terminated before the address is released" test "$(line_of 'terminate-instances' $O)" -lt "$(line_of 'release-address' $O)"
expect "database is deleted before the first security group" test "$(line_of 'delete-db-instance' $O)" -lt "$(line_of 'delete-security-group' $O)"
expect "RDS group is deleted before the EC2 group" test "$(line_of 'sg-rds' $O)" -lt "$(line_of 'sg-ec2' $O)"
expect "the user's own budget is never deleted" bash -c "! grep -q 'delete-budget' '$O'"

run_teardown "$TMP/empty.state" "$TMP/out2.txt"; rc=$?
expect "teardown with almost no state still exits 0" test $rc -eq 0
exit $FAILED
