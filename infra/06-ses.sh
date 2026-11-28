#!/usr/bin/env bash
# Verifies the admin address as an SES identity. SES starts in sandbox mode: it only sends to verified addresses,
# which is fine because the sender and recipient are both ADMIN_EMAIL.
. "$(dirname "$0")/lib.sh"

if exists sesv2 get-email-identity --email-identity "$ADMIN_EMAIL"; then
  log "SES identity $ADMIN_EMAIL exists"
else
  run aws sesv2 create-email-identity --email-identity "$ADMIN_EMAIL"
  save_state SES_CREATED 1   # so teardown only deletes an identity this project created
fi
log "Open the verification email SES sent to $ADMIN_EMAIL and click the link before testing alerts."
