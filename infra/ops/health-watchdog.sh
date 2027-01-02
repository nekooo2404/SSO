#!/usr/bin/env bash
# QTS SLA 99.9% Health Watchdog & Incident Alerting (Telegram + local log)
# Runs via cron every 5 minutes; deduplicates alerts using state transition tracking.
set -euo pipefail

STATE_FILE="${WATCHDOG_STATE_FILE:-${SSO_WATCHDOG_STATE:-/home/dev/.qts-watchdog.state}}"
ENV_FILE="${SSO_ENV_FILE:-/home/dev/SSO/infra/docker/.env}"
SSO_TRUST_URL="${WATCHDOG_SSO_TRUST_URL:-https://sso.qtsgroup.vn/api/v1/public/trust-status}"
QSYSTEM_URL="${WATCHDOG_QSYSTEM_URL:-https://qsystem.is-local.org/login}"

if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  source "$ENV_FILE" || true
  set +a
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

send_telegram() {
  local text="$1"
  if [ -n "${ALERT_TELEGRAM_BOT_TOKEN:-}" ] && [ -n "${ALERT_TELEGRAM_CHAT_ID:-}" ]; then
    curl -fsS --max-time 10 -X POST \
      "https://api.telegram.org/bot${ALERT_TELEGRAM_BOT_TOKEN}/sendMessage" \
      -d "chat_id=${ALERT_TELEGRAM_CHAT_ID}" \
      --data-urlencode "text=${text}" >/dev/null 2>&1 || true
  fi
}

notify_ops() {
  local severity="$1"
  local subject="$2"
  local title="$3"
  local summary="$4"
  local detail_status="$5"
  local detail_info="$6"
  send_telegram "${subject} — ${detail_info}"
  if [ -n "${ALERT_EMAIL_TO:-}" ] && [ -f "${SCRIPT_DIR}/send-qts-ops-email.py" ]; then
    python3 "${SCRIPT_DIR}/send-qts-ops-email.py" \
      --severity "$severity" \
      --subject "$subject" \
      --title "$title" \
      --summary "$summary" \
      --detail "Máy chủ=$(hostname)" \
      --detail "Trạng thái=${detail_status}" \
      --detail "Chi tiết=${detail_info}" >/dev/null 2>&1 || true
  fi
}

ISSUES=()

# 1. Check live SSO Trust Status endpoint
SSO_BODY="$(curl -fsS --max-time 12 "$SSO_TRUST_URL" 2>/dev/null || true)"
if [ -z "$SSO_BODY" ]; then
  ISSUES+=("Không thể kết nối cổng trạng thái SSO (${SSO_TRUST_URL})")
elif ! echo "$SSO_BODY" | grep -q '"overallStatus":"OPERATIONAL"'; then
  ISSUES+=("Hệ thống SSO báo trạng thái chưa ổn định (DEGRADED)")
fi

# 2. Check live QSystem endpoint
QS_CODE="$(curl -s -o /dev/null -w '%{http_code}' --max-time 12 "$QSYSTEM_URL" || echo "000")"
if [ "$QS_CODE" != "200" ] && [ "$QS_CODE" != "302" ] && [ "$QS_CODE" != "307" ]; then
  ISSUES+=("Cổng QSystem phản hồi mã lỗi HTTP ${QS_CODE}")
fi

# 3. Check unhealthy/restarting/exited critical containers (excluding clean Exited (0) one-shot init/migrate jobs)
UNHEALTHY="$(docker ps -a --format '{{.Names}}:{{.Status}}' \
  | grep -E '^(sso-|infra-(web|api|postgres)|qsystem-[a-z0-9-]+-)' \
  | grep -vE -- '-(s3-init|migrate)(-[0-9]+)?:Exited \(0\)' \
  | grep -iE 'unhealthy|restarting|exited' || true)"
if [ -n "$UNHEALTHY" ]; then
  ISSUES+=("Container gặp sự cố: ${UNHEALTHY}")
fi

PREV_STATE="OK"
if [ -f "$STATE_FILE" ]; then
  PREV_STATE="$(cat "$STATE_FILE" 2>/dev/null || echo "OK")"
fi

NOW_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
if [ "${#ISSUES[@]}" -gt 0 ]; then
  SUMMARY="$(printf ' | %s' "${ISSUES[@]}")"
  SUMMARY="${SUMMARY# | }"
  echo "[watchdog][${NOW_UTC}] ALERT: ${SUMMARY}"
  if [ "$PREV_STATE" != "ALERT" ]; then
    echo "ALERT" > "$STATE_FILE"
    notify_ops "critical" \
      "[QTS SSO] Cảnh báo sự cố hệ thống cần kiểm tra ngay" \
      "Phát hiện sự cố trên hệ thống QTS SSO & QSystem" \
      "Bộ giám sát tự động (Watchdog) vừa phát hiện thành phần dịch vụ hoạt động bất thường. Vui lòng kiểm tra ngay để đảm bảo dịch vụ không gián đoạn." \
      "Đang cảnh báo (Cần xử lý)" \
      "${SUMMARY}"
  fi
  exit 0
fi

echo "[watchdog][${NOW_UTC}] OK (SSO=OPERATIONAL, QSystem=${QS_CODE})"
if [ "$PREV_STATE" = "ALERT" ]; then
  echo "OK" > "$STATE_FILE"
  notify_ops "resolved" \
    "[QTS SSO] Hệ thống đã khôi phục hoạt động ổn định" \
    "Toàn bộ dịch vụ QTS SSO & QSystem đã ổn định trở lại" \
    "Bộ giám sát tự động xác nhận toàn bộ các thành phần cốt lõi đã quay lại trạng thái hoạt động bình thường." \
    "Ổn định (OPERATIONAL)" \
    "SSO=Hoạt động bình thường · QSystem HTTP ${QS_CODE}"
else
  echo "OK" > "$STATE_FILE"
fi
