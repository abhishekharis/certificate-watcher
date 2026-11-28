#!/usr/bin/env bash
# Shared helpers for the infra scripts. Source it; do not execute it.
#
# Safety model: every AWS call that CHANGES something goes through `run` / `capture`, which print the exact command
# first and, when DRY_RUN is set, do not execute it. Read-only lookups use `aws_read` / `exists`, which also print
# the command but always execute. Secret values are written to files in a private temp dir and passed as file://
# arguments, so they never appear in printed commands or logs. Never add `set -x`.
set -euo pipefail

INFRA_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$INFRA_DIR/.." && pwd)"
CONFIG_FILE="${CONFIG_FILE:-$INFRA_DIR/config.env}"
STATE_FILE="${STATE_FILE:-$INFRA_DIR/.state.env}"

die() { echo "ERROR: $*" >&2; exit 1; }
log() { printf '==> %s\n' "$*" >&2; }

[ -f "$CONFIG_FILE" ] || die "missing $CONFIG_FILE (copy infra/config.env.example to infra/config.env and fill it in)"
# shellcheck disable=SC1090
. "$CONFIG_FILE"
touch "$STATE_FILE"
# shellcheck disable=SC1090
. "$STATE_FILE"
: "${AWS_REGION:?set AWS_REGION in config.env}" "${ADMIN_EMAIL:?set ADMIN_EMAIL}" "${BUDGET_EMAIL:?set BUDGET_EMAIL}"
: "${INSTANCE_TYPE:?set INSTANCE_TYPE}" "${GITHUB_REPO:?set GITHUB_REPO}"
export AWS_REGION AWS_DEFAULT_REGION="$AWS_REGION" AWS_PAGER=""

PROJECT=certwatcher
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

dry() { [ -n "${DRY_RUN:-}" ]; }
show() { local prefix=$1; shift; printf '%s' "$prefix" >&2; printf ' %q' "$@" >&2; printf '\n' >&2; } # shell-quoted: copy-pasteable
run() { show +  "$@"; if ! dry; then "$@"; fi; }
capture() { # capture VAR cmd...  : like run, but stores stdout in VAR (a <VAR> placeholder in dry-run)
  local var=$1; shift
  show + "$@"
  if dry; then printf -v "$var" '<%s>' "$var"; else printf -v "$var" '%s' "$("$@")"; fi
}
aws_read() { show '?' aws "$@"; aws "$@"; }
exists() { show '?' aws "$@"; aws "$@" >/dev/null 2>&1; }
dump() { if dry; then sed 's/^/    | /' "$1" >&2; fi; } # show a NON-secret generated file in dry-run output
need() { # need VAR : require a value saved by an earlier script (placeholder in dry-run)
  local key=$1
  if [ -z "${!key:-}" ]; then
    if dry; then printf -v "$key" '<%s>' "$key"; else die "$key is not set; run the earlier infra scripts first"; fi
  fi
}
save_state() { # save_state KEY VALUE : persists across scripts (skipped in dry-run)
  local key=$1 value=$2
  printf -v "$key" '%s' "$value"
  if dry; then return 0; fi
  { grep -v "^${key}=" "$STATE_FILE" || true; printf '%s=%q\n' "$key" "$value"; } > "$STATE_FILE.tmp"
  mv "$STATE_FILE.tmp" "$STATE_FILE"
}
assert_account() { # refuse to delete anything unless the credentials belong to the account the state was written for
  local actual
  actual="$(aws sts get-caller-identity --query Account --output text 2>/dev/null)" || die "AWS credentials are not working"
  [ -n "${ACCOUNT_ID:-}" ] || die "no ACCOUNT_ID in $STATE_FILE; run 00-preflight.sh"
  [ "$actual" = "$ACCOUNT_ID" ] || die "these credentials belong to account $actual but the state is for $ACCOUNT_ID: refusing to delete anything"
}
reset_state() { # after a teardown the saved resource ids are stale; keep only the account
  if dry; then return 0; fi
  { grep '^ACCOUNT_ID=' "$STATE_FILE" || true; } > "$STATE_FILE.tmp"
  mv "$STATE_FILE.tmp" "$STATE_FILE"
}
soft() { # like run, but a failure (e.g. resource already gone) is logged and the script carries on: for teardown
  show + "$@"
  if ! dry; then "$@" || log "continuing after a failure: $1 $2 $3"; fi
}
confirm_name() { # confirm_name <resource-name> : typed confirmation for destructive steps (skipped in dry-run or with ASSUME_YES=1)
  if dry || [ -n "${ASSUME_YES:-}" ]; then return 0; fi
  local answer
  read -r -p "Type '$1' to confirm deletion: " answer
  [ "$answer" = "$1" ] || { log "skipped $1"; return 1; }
}
