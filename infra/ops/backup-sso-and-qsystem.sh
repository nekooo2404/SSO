#!/usr/bin/env bash
# QTS Enterprise 3-2-1 Encrypted Backup Script (PostgreSQL + Vault Raft Snapshot)
# - Encrypts archives with AES-256-CBC + PBKDF2 before touching off-site storage
# - Rotates local backups (default 14 days)
# - Syncs encrypted archives off-site over WireGuard (10.0.0.1) or optional S3/R2
# - Alerts Telegram on failure (when ALERT_TELEGRAM_BOT_TOKEN & ALERT_TELEGRAM_CHAT_ID are set)
set -euo pipefail

ENV_FILE="${SSO_ENV_FILE:-/home/dev/SSO/infra/docker/.env}"

if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  source "$ENV_FILE"
  set +a
fi

BACKUP_ROOT="${BACKUP_ROOT:-/home/dev/qts-backups}"
PASSPHRASE_FILE="${BACKUP_PASSPHRASE_FILE:-/home/dev/.qts-backup-passphrase}"
RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-14}"
OFFSITE_TARGET="${BACKUP_OFFSITE_TARGET:-}"
OFFSITE_SSH_KEY="${BACKUP_OFFSITE_SSH_KEY:-/home/dev/.ssh/qts_backup_ed25519}"
OFFSITE_SSH_PORT="${BACKUP_OFFSITE_SSH_PORT:-24700}"
S3_URI="${BACKUP_S3_URI:-}"

send_telegram() {
  local text="$1"
  if [ -n "${ALERT_TELEGRAM_BOT_TOKEN:-}" ] && [ -n "${ALERT_TELEGRAM_CHAT_ID:-}" ]; then
    curl -fsS --max-time 10 -X POST \
      "https://api.telegram.org/bot${ALERT_TELEGRAM_BOT_TOKEN}/sendMessage" \
      -d "chat_id=${ALERT_TELEGRAM_CHAT_ID}" \
      --data-urlencode "text=${text}" >/dev/null 2>&1 || true
  fi
}

send_email_alert() {
  local subject="$1"
  local body="$2"
  if [ -n "${ALERT_EMAIL_TO:-}" ] && [ -n "${SSO_REALM_SMTP_HOST:-}" ] && [ -n "${SSO_REALM_SMTP_USER:-}" ] && [ -n "${SSO_REALM_SMTP_PASSWORD:-}" ]; then
    ALERT_SUBJECT="$subject" ALERT_BODY="$body" python3 - <<'PY' >/dev/null 2>&1 || true
import os, smtplib
from email.message import EmailMessage

host = os.environ["SSO_REALM_SMTP_HOST"]
port = int(os.environ.get("SSO_REALM_SMTP_PORT", "465"))
user = os.environ["SSO_REALM_SMTP_USER"]
pw = os.environ["SSO_REALM_SMTP_PASSWORD"]
sender = os.environ.get("SSO_REALM_SMTP_FROM", user)
rcpts = [r.strip() for r in os.environ["ALERT_EMAIL_TO"].split(",") if r.strip()]
if not rcpts:
    raise SystemExit(0)

msg = EmailMessage()
msg["From"] = f"QTS Ops Alert <{sender}>"
msg["To"] = ", ".join(rcpts)
msg["Subject"] = os.environ["ALERT_SUBJECT"]
msg.set_content(os.environ["ALERT_BODY"] + "\n")

if port == 465:
    with smtplib.SMTP_SSL(host, port, timeout=15) as s:
        s.login(user, pw)
        s.send_message(msg)
else:
    with smtplib.SMTP(host, port, timeout=15) as s:
        s.starttls()
        s.login(user, pw)
        s.send_message(msg)
PY
  fi
}

notify_ops() {
  local subject="$1"
  local text="$2"
  send_telegram "$text"
  send_email_alert "$subject" "$text"
}

on_error() {
  local line="$1"
  local msg="[QTS BACKUP FAILED] Host=$(hostname) Line=${line} Time=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "$msg" >&2
  notify_ops "[QTS BACKUP FAILED] $(hostname)" "$msg"
  exit 1
}
trap 'on_error $LINENO' ERR

mkdir -p "$BACKUP_ROOT"
chmod 700 "$BACKUP_ROOT"

if [ ! -f "$PASSPHRASE_FILE" ]; then
  umask 077
  openssl rand -base64 32 > "$PASSPHRASE_FILE"
  chmod 600 "$PASSPHRASE_FILE"
  echo "[backup] Generated new AES-256 backup passphrase at $PASSPHRASE_FILE"
fi

STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
WORKDIR="$(mktemp -d "/tmp/qts-backup-${STAMP}.XXXXXX")"
trap 'rm -rf "$WORKDIR"' EXIT

echo "[backup] Starting QTS encrypted backup at $STAMP..."

# 1. SSO PostgreSQL dump (mandatory — never produce an empty backup and rotate out good ones)
if ! docker ps --format '{{.Names}}' | grep -qx 'sso-postgres'; then
  echo "[backup][ERROR] sso-postgres container is not running. Aborting backup." >&2
  exit 1
fi
echo "[backup] Dumping sso-postgres..."
docker exec sso-postgres sh -c 'pg_dumpall --clean --if-exists -U "${POSTGRES_USER:-postgres}"' > "$WORKDIR/sso-postgres.sql"

# 2. QSystem PostgreSQL dump(s) — shared DB + all dedicated Silo DB containers
QSYSTEM_PG="$(docker ps --format '{{.Names}}' | grep -E '^(infra-postgres|qsystem-postgres)' | head -n 1 || true)"
if [ -n "$QSYSTEM_PG" ]; then
  echo "[backup] Dumping ${QSYSTEM_PG}..."
  docker exec "$QSYSTEM_PG" sh -c 'pg_dumpall --clean --if-exists -U "${POSTGRES_USER:-postgres}"' > "$WORKDIR/qsystem-postgres.sql"
fi

while IFS= read -r silo_pg; do
  [ -z "$silo_pg" ] && continue
  echo "[backup] Dumping dedicated silo Postgres ${silo_pg}..."
  docker exec "$silo_pg" sh -c 'pg_dumpall --clean --if-exists -U "${POSTGRES_USER:-qsystem}"' > "$WORKDIR/${silo_pg}.sql"
done < <(docker ps --format '{{.Names}}' | grep -E '^qsystem-[a-z0-9-]+-postgres' || true)

# 3. Vault Raft snapshot (mandatory — fail loudly if sso-vault is down)
if ! docker ps --format '{{.Names}}' | grep -qx 'sso-vault'; then
  echo "[backup][ERROR] sso-vault container is not running. Aborting backup." >&2
  exit 1
fi
echo "[backup] Capturing sso-vault Raft state..."
if [ -n "${VAULT_BACKUP_TOKEN:-}" ]; then
  # Auto-renew periodic backup token so it stays valid across 30-day cycles
  docker exec -e "VAULT_TOKEN=${VAULT_BACKUP_TOKEN}" sso-vault \
    vault token renew >/dev/null 2>&1 || true
  docker exec -e "VAULT_TOKEN=${VAULT_BACKUP_TOKEN}" sso-vault \
    vault operator raft snapshot save /tmp/vault.snap >/dev/null
  docker cp sso-vault:/tmp/vault.snap "$WORKDIR/vault-raft.snap"
  docker exec sso-vault rm -f /tmp/vault.snap
else
  echo "[backup][WARN] VAULT_BACKUP_TOKEN is not set; falling back to raw /vault/data tar archive (less safe than raft snapshot)." >&2
  docker exec sso-vault sh -c 'tar -czf - -C /vault/data .' > "$WORKDIR/vault-raft-data.tar.gz"
fi

# 4. Metadata manifest
{
  echo "timestamp=${STAMP}"
  echo "host=$(hostname)"
  ls -lh "$WORKDIR"
} > "$WORKDIR/MANIFEST.txt"

ARCHIVE_ENC="${BACKUP_ROOT}/qts-backup-${STAMP}.tar.gz.enc"
ARCHIVE_SHA="${ARCHIVE_ENC}.sha256"

tar -czf - -C "$WORKDIR" . \
  | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:${PASSPHRASE_FILE}" -out "$ARCHIVE_ENC"
chmod 600 "$ARCHIVE_ENC"
(cd "$BACKUP_ROOT" && sha256sum "$(basename "$ARCHIVE_ENC")") > "$ARCHIVE_SHA"
chmod 600 "$ARCHIVE_SHA"

SIZE_HUMAN="$(du -h "$ARCHIVE_ENC" | awk '{print $1}')"
echo "[backup] Created encrypted archive: ${ARCHIVE_ENC} (${SIZE_HUMAN})"

# 5. Rotate local archives older than RETENTION_DAYS
find "$BACKUP_ROOT" -type f \( -name 'qts-backup-*.tar.gz.enc' -o -name 'qts-backup-*.sha256' \) -mtime "+${RETENTION_DAYS}" -delete

# 6. Off-site sync over WireGuard (e.g., root@10.0.0.1:/var/backups/qts-offsite)
OFFSITE_STATUS="local-only"
if [ -n "$OFFSITE_TARGET" ] && [ -f "$OFFSITE_SSH_KEY" ]; then
  echo "[backup] Syncing encrypted archive off-site to ${OFFSITE_TARGET}..."
  scp -i "$OFFSITE_SSH_KEY" -P "$OFFSITE_SSH_PORT" -o BatchMode=yes -o StrictHostKeyChecking=accept-new \
    "$ARCHIVE_ENC" "$ARCHIVE_SHA" "${OFFSITE_TARGET}/"
  # Rotate expired off-site archives so gateway disk stays healthy
  OFFSITE_HOST="${OFFSITE_TARGET%%:*}"
  OFFSITE_DIR="${OFFSITE_TARGET#*:}"
  if [ -n "$OFFSITE_HOST" ] && [ -n "$OFFSITE_DIR" ] && [ "$OFFSITE_DIR" != "/" ]; then
    ssh -i "$OFFSITE_SSH_KEY" -p "$OFFSITE_SSH_PORT" -o BatchMode=yes -o StrictHostKeyChecking=accept-new \
      "$OFFSITE_HOST" \
      "find '${OFFSITE_DIR}' -maxdepth 1 -type f \( -name 'qts-backup-*.tar.gz.enc' -o -name 'qts-backup-*.sha256' \) -mtime +${RETENTION_DAYS} -delete" \
      >/dev/null 2>&1 || true
  fi
  OFFSITE_STATUS="synced(${OFFSITE_TARGET})"
elif [ -z "$OFFSITE_TARGET" ]; then
  echo "[backup][WARN] Off-site WireGuard sync skipped: BACKUP_OFFSITE_TARGET is not set." >&2
else
  echo "[backup][WARN] Off-site WireGuard sync skipped: SSH key not found at ${OFFSITE_SSH_KEY}." >&2
fi

# 7. Optional S3 / Cloudflare R2 sync
if [ -n "$S3_URI" ] && command -v aws >/dev/null 2>&1; then
  aws s3 cp "$ARCHIVE_ENC" "${S3_URI}/" --only-show-errors
  aws s3 cp "$ARCHIVE_SHA" "${S3_URI}/" --only-show-errors
  OFFSITE_STATUS="${OFFSITE_STATUS}+s3"
elif [ -n "$S3_URI" ]; then
  echo "[backup][WARN] Off-site S3 sync skipped: aws CLI not installed." >&2
fi

echo "[backup] Completed successfully (${SIZE_HUMAN}, ${OFFSITE_STATUS})"
if [ "${ALERT_TELEGRAM_DAILY_BACKUP_OK:-false}" = "true" ]; then
  notify_ops "[QTS BACKUP OK] ${STAMP}" "[QTS BACKUP OK] ${STAMP} · Size=${SIZE_HUMAN} · Offsite=${OFFSITE_STATUS}"
fi
