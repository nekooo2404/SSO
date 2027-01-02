#!/usr/bin/env bash
# QTS 1-Command Encrypted Backup Verification & Restore Script
# Usage:
#   ./restore-backup.sh /home/dev/qts-backups/qts-backup-XXXX.tar.gz.enc             # safe --dry-run verify
#   ./restore-backup.sh /home/dev/qts-backups/qts-backup-XXXX.tar.gz.enc --execute   # actual DB restore
set -euo pipefail

ARCHIVE_ENC="${1:-}"
MODE="${2:---dry-run}"
PASSPHRASE_FILE="${BACKUP_PASSPHRASE_FILE:-/home/dev/.qts-backup-passphrase}"

if [ -z "$ARCHIVE_ENC" ] || [ ! -f "$ARCHIVE_ENC" ]; then
  echo "Usage: $0 <path-to-qts-backup-*.tar.gz.enc> [--dry-run|--execute]" >&2
  exit 1
fi
if [ ! -f "$PASSPHRASE_FILE" ]; then
  echo "ERROR: Passphrase file not found at $PASSPHRASE_FILE" >&2
  exit 1
fi

SHA_FILE="${ARCHIVE_ENC}.sha256"
if [ ! -f "$SHA_FILE" ]; then
  echo "ERROR: Missing checksum file ${SHA_FILE}. Refusing to restore unverified archive." >&2
  exit 1
fi
echo "[restore] Verifying SHA-256 checksum..."
(cd "$(dirname "$ARCHIVE_ENC")" && sha256sum -c "$(basename "$SHA_FILE")")

WORKDIR="$(mktemp -d "/tmp/qts-restore.XXXXXX")"
trap 'rm -rf "$WORKDIR"' EXIT

echo "[restore] Decrypting and extracting archive..."
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:${PASSPHRASE_FILE}" -in "$ARCHIVE_ENC" \
  | tar -xzf - -C "$WORKDIR"

echo "[restore] Archive contents:"
ls -lh "$WORKDIR"
if [ -f "$WORKDIR/MANIFEST.txt" ]; then
  echo "--- MANIFEST ---"
  cat "$WORKDIR/MANIFEST.txt"
fi

MODE="dry-run"
RESTORE_VAULT=0
shift || true
for arg in "$@"; do
  case "$arg" in
    --dry-run) MODE="--dry-run" ;;
    --execute) MODE="--execute" ;;
    --vault-snapshot) RESTORE_VAULT=1 ;;
    *)
      echo "Usage: $0 <path-to-qts-backup-*.tar.gz.enc> [--dry-run|--execute] [--vault-snapshot]" >&2
      exit 1
      ;;
  esac
done

if [ "$MODE" != "--execute" ]; then
  echo "[restore] DRY-RUN PASSED: Checksum valid, AES-256 decryption valid, archive readable."
  for dump in "$WORKDIR"/*.sql; do
    [ -f "$dump" ] && echo "[restore]   SQL dump found: $(basename "$dump")"
  done
  if [ -f "$WORKDIR/vault-raft.snap" ]; then
    echo "[restore] Vault Raft snapshot detected (vault-raft.snap). Pass --execute --vault-snapshot with VAULT_RESTORE_TOKEN set to restore Vault."
  elif [ -f "$WORKDIR/vault-raft-data.tar.gz" ]; then
    echo "[restore][WARN] Legacy tar fallback found (vault-raft-data.tar.gz). Restore manually with sso-vault stopped."
  fi
  echo "[restore] Re-run with --execute to restore databases."
  exit 0
fi

if [ -f "$WORKDIR/sso-postgres.sql" ] && docker ps --format '{{.Names}}' | grep -qx 'sso-postgres'; then
  echo "[restore] Restoring sso-postgres..."
  docker exec -i sso-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "${POSTGRES_USER:-postgres}"' < "$WORKDIR/sso-postgres.sql"
fi

QSYSTEM_PG="$(docker ps --format '{{.Names}}' | grep -E '^(infra-postgres|qsystem-postgres)' | head -n 1 || true)"
if [ -f "$WORKDIR/qsystem-postgres.sql" ] && [ -n "$QSYSTEM_PG" ]; then
  echo "[restore] Restoring ${QSYSTEM_PG}..."
  docker exec -i "$QSYSTEM_PG" sh -c 'psql -v ON_ERROR_STOP=1 -U "${POSTGRES_USER:-postgres}"' < "$WORKDIR/qsystem-postgres.sql"
fi

# Restore any dedicated silo Postgres dumps matching their running container names
for silo_dump in "$WORKDIR"/qsystem-*-postgres*.sql; do
  [ -f "$silo_dump" ] || continue
  silo_container="$(basename "$silo_dump" .sql)"
  if docker ps --format '{{.Names}}' | grep -qx "$silo_container"; then
    echo "[restore] Restoring silo database ${silo_container}..."
    docker exec -i "$silo_container" sh -c 'psql -v ON_ERROR_STOP=1 -U "${POSTGRES_USER:-postgres}"' < "$silo_dump"
  else
    echo "[restore][WARN] Skipping $(basename "$silo_dump"): container '${silo_container}' is not running." >&2
  fi
done

if [ -f "$WORKDIR/vault-raft.snap" ]; then
  if [ "$RESTORE_VAULT" -eq 1 ]; then
    if [ -z "${VAULT_RESTORE_TOKEN:-}" ]; then
      echo "ERROR: VAULT_RESTORE_TOKEN must be set when using --vault-snapshot." >&2
      exit 1
    fi
    if ! docker ps --format '{{.Names}}' | grep -qx 'sso-vault'; then
      echo "ERROR: sso-vault container is not running." >&2
      exit 1
    fi
    echo "[restore] Restoring Vault Raft snapshot (force)..."
    docker cp "$WORKDIR/vault-raft.snap" sso-vault:/tmp/vault-restore.snap
    docker exec -e "VAULT_TOKEN=${VAULT_RESTORE_TOKEN}" sso-vault \
      vault operator raft snapshot restore -force /tmp/vault-restore.snap
    docker exec sso-vault rm -f /tmp/vault-restore.snap
  else
    echo "[restore][INFO] vault-raft.snap present but skipped (pass --vault-snapshot with VAULT_RESTORE_TOKEN to restore, or run:"
    echo "  docker cp <snap> sso-vault:/tmp/vault.snap && docker exec -e VAULT_TOKEN=... sso-vault vault operator raft snapshot restore -force /tmp/vault.snap)"
  fi
elif [ -f "$WORKDIR/vault-raft-data.tar.gz" ]; then
  echo "[restore][WARN] vault-raft-data.tar.gz present (tar fallback). Stop sso-vault before extracting manually into Vault Raft data volume." >&2
fi

echo "[restore] Restore execution finished."
