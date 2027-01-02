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
    local from="${SSO_REALM_SMTP_FROM:-$SSO_REALM_SMTP_USER}"
    local port="${SSO_REALM_SMTP_PORT:-465}"
    local scheme="smtps"
    if [ "$port" = "587" ]; then
      scheme="smtp"
    fi
    local rcpt_args=()
    IFS=',' read -ra _rcpts <<< "$ALERT_EMAIL_TO"
    for r in "${_rcpts[@]}"; do
      r="$(echo "$r" | xargs)"
      [ -n "$r" ] && rcpt_args+=(--mail-rcpt "$r")
    done
    if [ "${#rcpt_args[@]}" -gt 0 ]; then
      printf 'From: QTS Ops Watchdog <%s>\r\nTo: %s\r\nSubject: %s\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n%s\r\n' \
        "$from" "$ALERT_EMAIL_TO" "$subject" "$body" \
        | curl -fsS --max-time 15 --ssl-reqd \
            --url "${scheme}://${SSO_REALM_SMTP_HOST}:${port}" \
            --user "${SSO_REALM_SMTP_USER}:${SSO_REALM_SMTP_PASSWORD}" \
            --mail-from "$from" \
            "${rcpt_args[@]}" \
            --upload-file - >/dev/null 2>&1 || true
    fi
  fi
}

notify_ops() {
  local subject="$1"
  local text="$2"
  send_telegram "$text"
  send_email_alert "$subject" "$text"
}

ISSUES=()

# 1. Check live SSO Trust Status endpoint
SSO_BODY="$(curl -fsS --max-time 12 "$SSO_TRUST_URL" 2>/dev/null || true)"
if [ -z "$SSO_BODY" ]; then
  ISSUES+=("SSO Trust endpoint unreachable (${SSO_TRUST_URL})")
elif ! echo "$SSO_BODY" | grep -q '"overallStatus":"OPERATIONAL"'; then
  ISSUES+=("SSO reported non-OPERATIONAL status")
fi

# 2. Check live QSystem endpoint
QS_CODE="$(curl -s -o /dev/null -w '%{http_code}' --max-time 12 "$QSYSTEM_URL" || echo "000")"
if [ "$QS_CODE" != "200" ] && [ "$QS_CODE" != "302" ] && [ "$QS_CODE" != "307" ]; then
  ISSUES+=("QSystem endpoint returned HTTP ${QS_CODE}")
fi

# 3. Check unhealthy/restarting/exited critical containers (excluding clean Exited (0) one-shot init/migrate jobs)
UNHEALTHY="$(docker ps -a --format '{{.Names}}:{{.Status}}' \
  | grep -E '^(sso-|infra-(web|api|postgres)|qsystem-[a-z0-9-]+-)' \
  | grep -vE -- '-(s3-init|migrate)(-[0-9]+)?:Exited \(0\)' \
  | grep -iE 'unhealthy|restarting|exited' || true)"
if [ -n "$UNHEALTHY" ]; then
  ISSUES+=("Unhealthy containers: ${UNHEALTHY}")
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
    notify_ops "[QTS SLA ALERT] $(hostname)" "[QTS SLA ALERT] ${NOW_UTC} — ${SUMMARY}"
  fi
  exit 0
fi

echo "[watchdog][${NOW_UTC}] OK (SSO=OPERATIONAL, QSystem=${QS_CODE})"
if [ "$PREV_STATE" = "ALERT" ]; then
  echo "OK" > "$STATE_FILE"
  notify_ops "[QTS SLA RECOVERED] $(hostname)" "[QTS SLA RECOVERED] ${NOW_UTC} — All QTS SSO & QSystem services back to OPERATIONAL."
else
  echo "OK" > "$STATE_FILE"
fi
