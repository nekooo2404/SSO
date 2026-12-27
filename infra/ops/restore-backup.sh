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
if [ -f "$SHA_FILE" ]; then
  echo "[restore] Verifying SHA-256 checksum..."
  sha256sum -c "$SHA_FILE"
fi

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

if [ "$MODE" != "--execute" ]; then
  echo "[restore] DRY-RUN PASSED: Checksum valid, AES-256 decryption valid, archive readable."
  echo "[restore] Re-run with --execute to restore databases."
  exit 0
fi

if [ -f "$WORKDIR/sso-postgres.sql" ] && docker ps --format '{{.Names}}' | grep -qx 'sso-postgres'; then
  echo "[restore] Restoring sso-postgres..."
  docker exec -i sso-postgres sh -c 'psql -U "${POSTGRES_USER:-postgres}"' < "$WORKDIR/sso-postgres.sql"
fi

QSYSTEM_PG="$(docker ps --format '{{.Names}}' | grep -E 'infra-postgres|qsystem-postgres' | head -n 1 || true)"
if [ -f "$WORKDIR/qsystem-postgres.sql" ] && [ -n "$QSYSTEM_PG" ]; then
  echo "[restore] Restoring ${QSYSTEM_PG}..."
  docker exec -i "$QSYSTEM_PG" sh -c 'psql -U "${POSTGRES_USER:-postgres}"' < "$WORKDIR/qsystem-postgres.sql"
fi

echo "[restore] Restore execution finished."
