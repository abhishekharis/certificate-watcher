#!/usr/bin/env bash
# Runs every infra script with DRY_RUN=1 against a stub `aws` and checks: nothing mutating is executed, the printed
# commands carry the security-relevant settings, and no secret value is printed.
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
INFRA=$(cd "$HERE/.." && pwd)
FAILED=0
pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; FAILED=1; }
expect() { local d=$1; shift; if "$@" >/dev/null 2>&1; then pass "$d"; else fail "$d"; fi; }

TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
mkdir "$TMP/bin"; LOG="$TMP/aws.log"; : > "$LOG"; OUT="$TMP/out.txt"; : > "$OUT"
cp "$INFRA/config.env.example" "$TMP/config.env"

# Stub aws: records every call; read-only lookups return canned values, everything else "not found" (exit 255).
cat > "$TMP/bin/aws" <<'STUB'
#!/usr/bin/env bash
echo "aws $*" >> "$CALL_LOG"
case "$1 $2" in
  "sts get-caller-identity") echo "123456789012	arn:aws:iam::123456789012:user/test" ;;
  "ec2 describe-vpcs") echo vpc-123 ;;
  "ec2 describe-subnets") echo "subnet-1 subnet-2" ;;
  "ec2 describe-managed-prefix-lists") echo pl-3b927c52 ;;
  "ssm get-parameter") case "$*" in *ami-amazon-linux*) echo ami-0abc ;; *) exit 255 ;; esac ;;
  "cloudfront list-cache-policies") echo cache-policy-id ;;
  "cloudfront list-origin-request-policies") echo origin-request-policy-id ;;
  "--version "*|"--version") echo "aws-cli/2.0.0" ;;
  *) exit 255 ;;
esac
STUB
chmod +x "$TMP/bin/aws"

for script in "$INFRA"/[0-9][0-9]-*.sh; do
  name=$(basename "$script")
  CONFIG_FILE="$TMP/config.env" STATE_FILE="$TMP/state.env" DRY_RUN=1 CALL_LOG="$LOG" PATH="$TMP/bin:$PATH" \
    bash "$script" >> "$OUT" 2>&1 < /dev/null
  expect "$name: dry run exits 0" test $? -eq 0
done

# (a) no mutating AWS call was actually executed
MUTATING='^aws [a-z0-9-]+ (create|put|delete|update|run|allocate|associate|attach|authorize|add|publish|terminate|release|register|send|disable|enable|modify|tag|set|start|stop)'
expect "dry run executes no mutating aws call" bash -c "! grep -Eq '$MUTATING' '$LOG'"

# (b) security-relevant settings appear in the printed commands
for needle in '--no-publicly-accessible' 'com.amazonaws.global.cloudfront.origin-facing' 'Managed-CachingDisabled' \
              'Managed-AllViewerExceptHostHeader' 'repo:abhishekharis/certificate-watcher:ref:refs/heads/main' \
              'HttpTokens=required' 'HttpPutResponseHopLimit=2' 'BlockPublicPolicy=true'; do
  expect "prints: $needle" grep -qF -- "$needle" "$OUT"
done
expect "budget amount is 5 USD" grep -Eq '"Amount": *"5"' "$OUT"

# (c) no secret value is printed
expect "secure parameters are written from files, never inline" bash -c "! grep -E 'put-parameter' '$OUT' | grep SecureString | grep -v 'file://' | grep -q ."
expect "origin secret header is not printed" bash -c "! grep -E 'X-Origin-Verify' '$OUT' | grep -Evq '__ORIGIN_VERIFY__|Name|name|HeaderName'"

# (d) no distribution-wide custom error responses (they would rewrite API errors into index.html)
expect "no CustomErrorResponses anywhere in infra" bash -c "! grep -R --exclude-dir=test --include='*.sh' --include='*.json' 'CustomErrorResponses' '$INFRA'"

exit $FAILED
