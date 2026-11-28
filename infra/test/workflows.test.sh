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
expect "VM deploy job only runs when VM_HOST is set" ruby_check 'w=YAML.load_file(ARGV[0]); abort unless w["jobs"]["deploy-vm"]["if"].to_s.include?("vars.VM_HOST")'
expect "VM deploy can be started by hand" ruby_check 'w=YAML.load_file(ARGV[0]); abort unless (w["on"] || w[true]).key?("workflow_dispatch")'
expect "VM deploy never echoes the SSH key" bash -c "! grep -nE 'echo .*VM_SSH_KEY' '$W/deploy.yml'"
expect "VM deploy pushes only to ghcr.io" bash -c "grep -q 'IMAGE_BASE: ghcr.io/' '$W/deploy.yml' && ! grep 'docker push' '$W/deploy.yml' | grep -v IMAGE_BASE | grep -qE '^.*docker push (\"?[^\"\$ ])'"
expect "the registry token is passed through env, not written into the script" bash -c "! grep -E 'echo \"\\\$\{\{ secrets.GITHUB_TOKEN' '$W/deploy.yml'"
expect "CI runs once per push to main (only Deploy calls it; ci.yml has no push trigger)" ruby -ryaml -e 'c=YAML.load_file(ARGV[0]); t=(c["on"] || c[true]); abort if t.key?("push"); d=YAML.load_file(ARGV[1]); abort unless d["jobs"]["ci"]["uses"].include?("ci.yml")' "$W/ci.yml" "$W/deploy.yml"
expect "no second workflow also calls ci.yml" bash -c "[ \$(grep -l 'uses: ./.github/workflows/ci.yml' '$W'/*.yml | wc -l) -eq 1 ]"
for f in "$W"/*.yml; do expect "$(basename "$f") parses as YAML" ruby -ryaml -e 'YAML.load_file(ARGV[0])' "$f"; done
exit $FAILED
