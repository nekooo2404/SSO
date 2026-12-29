#!/usr/bin/env bash
# Configure Production Transactional SMTP across Keycloak realms (platform + all active tenant realms)
# and optionally send a live Telegram alert test via the configured Watchdog bot.
#
# Usage:
#   SMTP_HOST=smtp.gmail.com SMTP_PORT=587 SMTP_USER=no-reply@qtsgroup.vn \
#   SMTP_PASSWORD='app-password' SMTP_FROM=no-reply@qtsgroup.vn \
#   ./configure-production-smtp.sh [--dry-run] [--test-telegram]
set -euo pipefail

ENV_FILE="${SSO_ENV_FILE:-/home/dev/SSO/infra/docker/.env}"
DRY_RUN=0
TEST_TELEGRAM=0
for arg in "$@"; do
  case "$arg" in
    --dry-run) DRY_RUN=1 ;;
    --test-telegram) TEST_TELEGRAM=1 ;;
  esac
done

if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  source "$ENV_FILE"
  set +a
fi

if [ "$TEST_TELEGRAM" -eq 1 ]; then
  if [ -z "${ALERT_TELEGRAM_BOT_TOKEN:-}" ] || [ -z "${ALERT_TELEGRAM_CHAT_ID:-}" ]; then
    echo "ERROR: ALERT_TELEGRAM_BOT_TOKEN and ALERT_TELEGRAM_CHAT_ID must be set in $ENV_FILE or env." >&2
    exit 2
  fi
  MSG="[QTS Identity Watchdog] Production Telegram alert channel verified at $(date -u '+%Y-%m-%dT%H:%M:%SZ') on $(hostname)."
  if [ "$DRY_RUN" -eq 1 ]; then
    echo "[DRY-RUN] Would send Telegram test alert to chat ${ALERT_TELEGRAM_CHAT_ID}"
  else
    curl -fsS -X POST "https://api.telegram.org/bot${ALERT_TELEGRAM_BOT_TOKEN}/sendMessage" \
      -d "chat_id=${ALERT_TELEGRAM_CHAT_ID}" \
      --data-urlencode "text=${MSG}" >/dev/null
    echo "Telegram test alert delivered successfully."
  fi
fi

if [ -z "${SMTP_HOST:-}" ] || [ -z "${SMTP_FROM:-}" ]; then
  if [ "$TEST_TELEGRAM" -eq 1 ]; then
    exit 0
  fi
  echo "ERROR: SMTP_HOST and SMTP_FROM are required (e.g., smtp.resend.com, smtp.gmail.com, email-smtp.ap-southeast-1.amazonaws.com)." >&2
  exit 2
fi

SMTP_PORT="${SMTP_PORT:-587}"
SMTP_STARTTLS="${SMTP_STARTTLS:-true}"
SMTP_SSL="${SMTP_SSL:-false}"
SMTP_AUTH="${SMTP_AUTH:-true}"
SMTP_FROM_DISPLAY_NAME="${SMTP_FROM_DISPLAY_NAME:-QTS Identity Security}"

echo "=== Verifying TCP reachability to ${SMTP_HOST}:${SMTP_PORT} ==="
if [ "$DRY_RUN" -eq 0 ]; then
  timeout 5 bash -c 'exec 3<>"/dev/tcp/$1/$2"' _ "$SMTP_HOST" "$SMTP_PORT" || {
    echo "ERROR: Cannot reach ${SMTP_HOST}:${SMTP_PORT} from host." >&2
    exit 1
  }
  echo "TCP connectivity OK."
fi

if [ "$DRY_RUN" -eq 1 ]; then
  echo "[DRY-RUN] Would configure Keycloak SMTP host=${SMTP_HOST}:${SMTP_PORT} from=${SMTP_FROM} starttls=${SMTP_STARTTLS} ssl=${SMTP_SSL} on platform and all active tenant realms."
  exit 0
fi

KCADM_CFG="/tmp/kcadm-smtp-$$.config"
cleanup_kcadm() {
  docker exec sso-keycloak rm -f "$KCADM_CFG" >/dev/null 2>&1 || true
}
trap cleanup_kcadm EXIT

docker exec sso-keycloak sh -c "/opt/keycloak/bin/kcadm.sh config credentials \
  --config '${KCADM_CFG}' \
  --server http://localhost:8080 --realm master \
  --user \"\$KC_BOOTSTRAP_ADMIN_USERNAME\" --password \"\$KC_BOOTSTRAP_ADMIN_PASSWORD\"" >/dev/null

REALMS=("platform")
while IFS= read -r slug; do
  [ -n "$slug" ] && REALMS+=("$slug")
done < <(docker exec sso-postgres sh -c 'psql -U "${POSTGRES_USER:-postgres}" -d management -tAc "SELECT slug FROM tenants WHERE status = '\''ACTIVE'\''"')

for realm in "${REALMS[@]}"; do
  echo "Configuring production SMTP on Keycloak realm '${realm}'..."
  kcadm_args=(
    update "realms/${realm}"
    --config "$KCADM_CFG"
    -s "smtpServer.host=${SMTP_HOST}"
    -s "smtpServer.port=${SMTP_PORT}"
    -s "smtpServer.from=${SMTP_FROM}"
    -s "smtpServer.fromDisplayName=${SMTP_FROM_DISPLAY_NAME}"
    -s "smtpServer.starttls=${SMTP_STARTTLS}"
    -s "smtpServer.ssl=${SMTP_SSL}"
    -s "smtpServer.auth=${SMTP_AUTH}"
  )
  if [ -n "${SMTP_USER:-}" ]; then
    kcadm_args+=(-s "smtpServer.user=${SMTP_USER}")
  fi
  if [ -n "${SMTP_PASSWORD:-}" ]; then
    kcadm_args+=(-s "smtpServer.password=${SMTP_PASSWORD}")
  fi
  docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh "${kcadm_args[@]}" >/dev/null
  echo "  -> Realm '${realm}' updated."
done

echo "SMTP_PRODUCTION_CONFIGURED=true"
