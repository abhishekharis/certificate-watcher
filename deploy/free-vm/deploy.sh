#!/usr/bin/env bash
# Runs ON the VM as the deploy user:  ./deploy.sh <image-tag>
# Pulls the tag, restarts the stack, waits for the backend to report UP (max 120 s) and records the tag.
# If the new release never becomes healthy it restarts the previous tag and exits non-zero, so the deploy fails
# loudly while the site stays up. Reads /opt/certwatcher/.env; never prints it.
set -euo pipefail

TAG="${1:-}"
if [ -z "$TAG" ]; then
  echo "usage: $0 <image-tag>" >&2
  exit 2
fi

cd "${DEPLOY_DIR:-/opt/certwatcher}"
COMPOSE=(docker compose -f docker-compose.prod.yml --env-file .env)
PREVIOUS="$(cat .tag 2>/dev/null || true)"

start() { TAG="$1" "${COMPOSE[@]}" up -d; }

wait_healthy() {
  local attempt
  for attempt in $(seq 1 24); do
    if "${COMPOSE[@]}" exec -T backend wget -qO- http://localhost:8080/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
      return 0
    fi
    sleep 5
  done
  return 1
}

if ! TAG="$TAG" "${COMPOSE[@]}" pull; then
  echo "Cannot pull tag $TAG; the running release was left untouched" >&2
  exit 1
fi

start "$TAG"
if wait_healthy; then
  printf '%s' "$TAG" > .tag
  # drop unused images older than 3 days (old releases), not only dangling ones, so the small disk does not fill up
  docker image prune -af --filter 'until=72h' >/dev/null 2>&1 || true
  echo "Deployed $TAG"
  exit 0
fi

echo "Release $TAG failed its health check" >&2
if [ -n "$PREVIOUS" ]; then
  echo "Rolling back to $PREVIOUS" >&2
  start "$PREVIOUS"
  wait_healthy || echo "WARNING: previous release $PREVIOUS is not healthy either" >&2
else
  echo "No previous release to roll back to; taking the failed stack down (data volumes are kept)" >&2
  "${COMPOSE[@]}" down || true
fi
exit 1
