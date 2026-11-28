#!/usr/bin/env bash
# Static checks on the GitHub workflows.
set -u
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(cd "$HERE/../.." && pwd)
FAILED=0
pass() { echo "ok   - $1"; }; fail() { echo "FAIL - $1"; FAILED=1; }
expect() { local d=$1; shift; if "$@" >/dev/null 2>&1; then pass "$d"; else fail "$d"; fi; }
W="$ROOT/.github/workflows"

ruby_check() { ruby -ryaml -e "$1" "$W/deploy.yml"; }
expect "deploy job only runs when AWS_ROLE_ARN is set" ruby_check 'w=YAML.load_file(ARGV[0]); abort unless w["jobs"]["deploy"]["if"].to_s.include?("vars.AWS_ROLE_ARN")'
expect "ci job (reusable) has no condition" ruby_check 'w=YAML.load_file(ARGV[0]); abort if w["jobs"]["ci"].key?("if")'
expect "deploy workflow requests an OIDC token" grep -q 'id-token: write' "$W/deploy.yml"
expect "no workflow holds static AWS keys" bash -c "! grep -rqE 'AWS_ACCESS_KEY_ID|AWS_SECRET_ACCESS_KEY' '$W'"
expect "VM deploy job only runs when VM_HOST is set" ruby -ryaml -e 'w=YAML.load_file(ARGV[0]); abort unless w["jobs"]["deploy"]["if"].to_s.include?("vars.VM_HOST")' "$W/deploy-vm.yml"
expect "VM deploy never echoes the SSH key" bash -c "! grep -nE 'echo .*VM_SSH_KEY' '$W/deploy-vm.yml'"
expect "VM deploy pushes only to ghcr.io" bash -c "grep -q 'IMAGE_BASE: ghcr.io/' '$W/deploy-vm.yml' && ! grep 'docker push' '$W/deploy-vm.yml' | grep -v IMAGE_BASE | grep -q ."
for f in "$W"/*.yml; do expect "$(basename "$f") parses as YAML" ruby -ryaml -e 'YAML.load_file(ARGV[0])' "$f"; done
exit $FAILED
