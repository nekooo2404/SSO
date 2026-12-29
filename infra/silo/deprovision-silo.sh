#!/usr/bin/env bash
# Safely stop and remove a Dedicated/Silo QSystem instance without affecting other enterprises.
# Usage: ./deprovision-silo.sh <tenant_slug> [--purge-volumes]
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: $0 <tenant_slug> [--purge-volumes]" >&2
  exit 2
fi

TENANT_SLUG="$1"
if ! [[ "$TENANT_SLUG" =~ ^[a-z0-9][a-z0-9-]{1,48}$ ]] || [ "$TENANT_SLUG" = "platform" ] || [ "$TENANT_SLUG" = "master" ]; then
  echo "ERROR: Invalid tenant_slug '$TENANT_SLUG'. Must match ^[a-z0-9][a-z0-9-]{1,48}$ and not be platform/master." >&2
  exit 2
fi

PURGE="false"
if [ -n "${2:-}" ]; then
  if [ "$2" = "--purge-volumes" ]; then
    PURGE="true"
  else
    echo "ERROR: Unknown option '$2'. Usage: $0 <tenant_slug> [--purge-volumes]" >&2
    exit 2
  fi
fi

SILO_ROOT="${SILO_ROOT:-/home/dev/QSystem/silos}"
SILO_DIR="${SILO_ROOT}/${TENANT_SLUG}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT="qsystem-${TENANT_SLUG}"

if [ ! -f "$SILO_DIR/.env" ]; then
  echo "ERROR: Silo '$TENANT_SLUG' not found at $SILO_DIR" >&2
  exit 1
fi

if [ "$PURGE" = "true" ]; then
  docker compose -p "$PROJECT" --env-file "$SILO_DIR/.env" -f "$SCRIPT_DIR/docker-compose.silo.yml" down -v --remove-orphans
  rm -rf "$SILO_DIR"
  echo "[OK] Deprovisioned and purged all data for Silo '${TENANT_SLUG}'."
else
  docker compose -p "$PROJECT" --env-file "$SILO_DIR/.env" -f "$SCRIPT_DIR/docker-compose.silo.yml" down --remove-orphans
  echo "[OK] Stopped Silo '${TENANT_SLUG}' (volumes preserved under project '${PROJECT}')."
fi
