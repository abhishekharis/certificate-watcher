#!/usr/bin/env bash
# Checks the tooling and shows which account/region the other scripts will act on. Changes nothing.
. "$(dirname "$0")/lib.sh"

aws_read --version >&2 || die "AWS CLI v2 not found (brew install awscli)"
identity="$(aws_read sts get-caller-identity --query '[Account,Arn]' --output text)" || die "AWS credentials are not configured (aws configure sso)"
ACCOUNT_ID="$(printf '%s' "$identity" | cut -f1)"
log "Account: $ACCOUNT_ID"
log "Caller:  $(printf '%s' "$identity" | cut -f2)"
log "Region:  $AWS_REGION   Instance type: $INSTANCE_TYPE   Admin email: $ADMIN_EMAIL"
log "Check Billing -> Free Tier in the console: is this account on the free plan, and is $INSTANCE_TYPE free-tier eligible here?"
save_state ACCOUNT_ID "$ACCOUNT_ID"
