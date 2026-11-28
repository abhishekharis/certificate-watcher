#!/usr/bin/env bash
# Generates the application secrets and stores them in SSM Parameter Store as SecureStrings (never printed, never
# in command lines: each value goes through a private temp file). Existing parameters are left alone.
. "$(dirname "$0")/lib.sh"

put_secret() { # put_secret <name> <generator-command...>
  local name=$1; shift
  if exists ssm get-parameter --name "/$PROJECT/$name"; then log "/$PROJECT/$name already exists"; return 0; fi
  "$@" | tr -d '\n' > "$WORK_DIR/$name.value"
  run aws ssm put-parameter --name "/$PROJECT/$name" --type SecureString --value "file://$WORK_DIR/$name.value"
  log "stored /$PROJECT/$name"
  if [ "$name" = admin-password ] && ! dry; then
    if [ -n "${SHOW_ADMIN_PASSWORD:-}" ]; then
      printf '\n*** Admin password (shown ONCE, store it in a password manager): %s\n\n' "$(cat "$WORK_DIR/$name.value")" >&2
    else
      log "admin password not printed. Read it yourself with:"
      log "  aws ssm get-parameter --name /$PROJECT/admin-password --with-decryption --query Parameter.Value --output text"
    fi
  fi
}

put_secret jwt-secret openssl rand -base64 48              # >= 32 bytes, required by the backend
put_secret db-password openssl rand -hex 24                # hex: safe for RDS (no / @ " or spaces)
put_secret admin-password openssl rand -base64 18
put_secret origin-verify openssl rand -hex 32              # CloudFront -> backend header value

if exists ssm get-parameter --name "/$PROJECT/admin-email"; then
  log "/$PROJECT/admin-email already exists"
else
  run aws ssm put-parameter --name "/$PROJECT/admin-email" --type String --value "$ADMIN_EMAIL"
fi
