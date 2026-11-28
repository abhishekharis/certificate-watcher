#!/usr/bin/env bash
# Runs ON the EC2 instance (as root; copied to /opt/certwatcher/run-backend.sh and invoked through SSM Run Command).
#
#   run-backend.sh <image-tag>
#
# Pulls the tag from ECR, starts it, waits for /actuator/health to report UP (max 120 s), and records the tag in SSM.
# If the new release never becomes healthy it restarts the previous one and exits non-zero, so the deploy fails
# loudly while the site stays up. Secrets are read from SSM Parameter Store and handed to Docker through the
# environment ("-e NAME" with no value), so they never appear on a command line or in this script's output.
# Do NOT enable `set -x` here: it would print them.
set -euo pipefail

TAG="${1:-}"
if [ -z "$TAG" ]; then
  echo "usage: $0 <image-tag>" >&2
  exit 2
fi

DEPLOY_ENV="${DEPLOY_ENV:-/etc/certwatcher/deploy.env}"   # written once by the instance bootstrap (ECR_REPO_URI, AWS_REGION)
if [ -f "$DEPLOY_ENV" ]; then
  # shellcheck disable=SC1090
  . "$DEPLOY_ENV"
fi
: "${ECR_REPO_URI:?ECR_REPO_URI is required}"
: "${AWS_REGION:?AWS_REGION is required}"
export AWS_REGION AWS_DEFAULT_REGION="$AWS_REGION"

param() { aws ssm get-parameter --name "/certwatcher/$1" --with-decryption --query Parameter.Value --output text; }
put_param() { aws ssm put-parameter --name "/certwatcher/$1" --value "$2" --type String --overwrite >/dev/null; }

PREVIOUS="$(param image-tag 2>/dev/null || true)"
DB_HOST="$(param db-host)"
ADMIN_EMAIL="$(param admin-email)"
export DB_PASSWORD APP_JWT_SECRET APP_ADMIN_PASSWORD APP_ORIGIN_VERIFY_SECRET
DB_PASSWORD="$(param db-password)"
APP_JWT_SECRET="$(param jwt-secret)"
APP_ADMIN_PASSWORD="$(param admin-password)"
APP_ORIGIN_VERIFY_SECRET="$(param origin-verify)"

aws ecr get-login-password --region "$AWS_REGION" | docker login --username AWS --password-stdin "${ECR_REPO_URI%%/*}" >/dev/null

# Pull before touching anything: an unknown tag must leave the running release alone.
if ! docker pull "$ECR_REPO_URI:$TAG" >/dev/null; then
  echo "Cannot pull $ECR_REPO_URI:$TAG; the running release was left untouched" >&2
  exit 1
fi

start_container() {
  docker rm -f certwatcher >/dev/null 2>&1 || true
  docker run -d --name certwatcher --restart unless-stopped -p 80:8080 \
    -e SPRING_PROFILES_ACTIVE=aws \
    -e "DB_URL=jdbc:postgresql://${DB_HOST}:5432/certwatcher?sslmode=require" \
    -e DB_USERNAME=certwatcher -e DB_PASSWORD \
    -e APP_JWT_SECRET -e APP_ADMIN_PASSWORD -e APP_ORIGIN_VERIFY_SECRET \
    -e "APP_ADMIN_EMAIL=${ADMIN_EMAIL}" -e "APP_ALERT_FROM=${ADMIN_EMAIL}" \
    -e "AWS_REGION=${AWS_REGION}" \
    -e JAVA_TOOL_OPTIONS=-Xmx512m \
    "$ECR_REPO_URI:$1" >/dev/null
}

wait_healthy() {
  local attempt
  for attempt in $(seq 1 24); do
    if curl -fsS http://localhost/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
      return 0
    fi
    sleep 5
  done
  return 1
}

start_container "$TAG"
if wait_healthy; then
  if [ -n "$PREVIOUS" ]; then
    put_param image-tag-previous "$PREVIOUS"
  fi
  put_param image-tag "$TAG"
  echo "Deployed $TAG"
  exit 0
fi

echo "Release $TAG failed its health check" >&2
if [ -n "$PREVIOUS" ]; then
  echo "Rolling back to $PREVIOUS" >&2
  start_container "$PREVIOUS"
  wait_healthy || echo "WARNING: previous release $PREVIOUS is not healthy either" >&2
else
  echo "No previous release to roll back to; removing the failed container" >&2
  docker rm -f certwatcher >/dev/null 2>&1 || true
fi
exit 1
