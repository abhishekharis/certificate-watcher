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
# --- SES identity is deleted only if 06-ses.sh created it
echo "SES_CREATED=1" >> "$TMP/full.state"
run_teardown "$TMP/full.state" "$TMP/out3.txt"
expect "SES identity created by us is deleted" grep -q "delete-email-identity" "$TMP/out3.txt"
run_teardown "$TMP/empty.state" "$TMP/out4.txt"
expect "a pre-existing SES identity is left alone" bash -c "! grep -q 'delete-email-identity' '$TMP/out4.txt'"

# --- real (non-dry) runs against a stub that succeeds
mkdir "$TMP/real"; cp -r "$TMP/bin" "$TMP/real/bin"
cat > "$TMP/real/bin/aws" <<'STUB'
#!/usr/bin/env bash
echo "aws $*" >> "$CALL_LOG"
case "$1 $2" in
  "sts get-caller-identity") echo "${STUB_ACCOUNT:-123456789012}" ;;
  "cloudfront get-distribution-config") echo '{"ETag":"E1","DistributionConfig":{"Enabled":true}}' ;;
  "cloudfront get-distribution") echo E2 ;;
esac
exit 0
STUB
printf '#!/usr/bin/env bash\nexit 0\n' > "$TMP/real/bin/sleep"; chmod +x "$TMP/real/bin/"*
real_teardown() { # real_teardown <state> <account-the-credentials-belong-to>; exit code in $RC
  : > "$TMP/real.log"
  CONFIG_FILE="$TMP/config.env" STATE_FILE="$1" ASSUME_YES=1 STUB_ACCOUNT="$2" CALL_LOG="$TMP/real.log" PATH="$TMP/real/bin:$PATH" \
    bash "$INFRA/99-teardown.sh" > "$TMP/real.out" 2>&1 < /dev/null; RC=$?
}

cp "$TMP/full.state" "$TMP/wrong.state"; real_teardown "$TMP/wrong.state" 999999999999
expect "wrong account: refuses to run" test "$RC" -ne 0
expect "wrong account: deletes nothing" bash -c "! grep -qE 'delete|terminate|release' '$TMP/real.log'"

cp "$TMP/full.state" "$TMP/ok.state"; real_teardown "$TMP/ok.state" 123456789012
expect "right account: finishes and the inventory is clean" test "$RC" -eq 0
expect "right account: forgets the old resource ids (keeps only the account)" bash -c "! grep -v '^ACCOUNT_ID=' '$TMP/ok.state' | grep -q ."
exit $FAILED
