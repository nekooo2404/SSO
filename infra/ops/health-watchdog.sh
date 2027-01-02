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
msg["From"] = f"QTS Ops Watchdog <{sender}>"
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
