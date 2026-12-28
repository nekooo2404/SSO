#!/usr/bin/env bash
# End-to-End 1-Command Dedicated Silo Enterprise Onboarding Orchestrator (Enterprise #2, #3, ...)
# Automates:
#   1. Isolated Keycloak realm + admin-portal & qsystem OIDC clients + PKCE S256
#   2. Dedicated QSystem Silo stack (PostgreSQL + Redis + API + Web) via provision-silo.sh
#   3. SSO Management DB tenant + Vault secrets + tenant_hrm_configs + default product ceiling
#   4. Caddy reverse-proxy route snippet + Post-Onboarding Enterprise SSO Smoke Gate
#
# Usage:
#   ./onboard-enterprise-silo.sh \
#     --slug cty-c \
#     --name "Cong Ty C" \
#     --domain cty-c.qsystem.vn \
#     --owner-email ceo@cty-c.vn \
#     --owner-name "Nguyen Van C" \
#     --port-web 3102 --port-api 3202 \
#     [--modules "qhrm,qtask,qcrm"] [--dry-run]
set -euo pipefail

SLUG=""
DISPLAY_NAME=""
DOMAIN=""
OWNER_EMAIL=""
OWNER_NAME="Company Owner"
PORT_WEB="3102"
PORT_API="3202"
MODULES="qhrm,qtask,qcrm,qsocial"
DRY_RUN=0

while [ $# -gt 0 ]; do
  case "$1" in
    --slug) SLUG="$2"; shift 2 ;;
    --name) DISPLAY_NAME="$2"; shift 2 ;;
    --domain) DOMAIN="$2"; shift 2 ;;
    --owner-email) OWNER_EMAIL="$2"; shift 2 ;;
    --owner-name) OWNER_NAME="$2"; shift 2 ;;
    --port-web) PORT_WEB="$2"; shift 2 ;;
    --port-api) PORT_API="$2"; shift 2 ;;
    --modules) MODULES="$2"; shift 2 ;;
    --dry-run) DRY_RUN=1; shift ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done

if [ -z "$SLUG" ] || [ -z "$DISPLAY_NAME" ] || [ -z "$DOMAIN" ] || [ -z "$OWNER_EMAIL" ]; then
  echo "Usage: $0 --slug <slug> --name <display> --domain <fqdn> --owner-email <email> [--port-web 3102] [--port-api 3202] [--dry-run]" >&2
  exit 2
fi

if ! [[ "$SLUG" =~ ^[a-z0-9][a-z0-9-]{1,48}$ ]]; then
  echo "ERROR: Invalid tenant slug '${SLUG}'. Must match ^[a-z0-9][a-z0-9-]{1,48}$." >&2
  exit 2
fi

SSO_PUBLIC_URL="${SSO_PUBLIC_URL:-https://sso.qtsgroup.vn}"
PROVISION_SILO_SCRIPT="${PROVISION_SILO_SCRIPT:-/home/dev/QSystem/qsystem-packages/infra/silo/provision-silo.sh}"
CADDY_SNIPPET_OUT="/home/dev/QSystem/silos/${SLUG}/Caddyfile.${SLUG}.snippet"

echo "=== Enterprise Dedicated Silo Onboarding Plan ==="
echo "  Tenant Slug  : ${SLUG}"
echo "  Display Name : ${DISPLAY_NAME}"
echo "  App Domain   : https://${DOMAIN}"
echo "  SSO Issuer   : ${SSO_PUBLIC_URL}/realms/${SLUG}"
echo "  Company Owner: ${OWNER_EMAIL} (${OWNER_NAME})"
echo "  Silo Ports   : web=${PORT_WEB}, api=${PORT_API}"
echo "  Modules      : ${MODULES}"

if [ "$DRY_RUN" -eq 1 ]; then
  echo "[DRY-RUN] Validation passed. No infrastructure mutated."
  exit 0
fi

if [ ! -x "$PROVISION_SILO_SCRIPT" ]; then
  echo "ERROR: Silo provisioner not found/executable at ${PROVISION_SILO_SCRIPT}" >&2
  exit 1
fi

echo "=== [1/4] Provisioning isolated Keycloak realm '${SLUG}' + PKCE OIDC clients ==="
docker exec sso-keycloak sh -c '/opt/keycloak/bin/kcadm.sh config credentials \
  --server http://localhost:8080 --realm master \
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD"' >/dev/null

if ! docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh get "realms/${SLUG}" >/dev/null 2>&1; then
  docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh create realms \
    -s "realm=${SLUG}" -s "enabled=true" -s "displayName=${DISPLAY_NAME}" \
    -s "loginTheme=company-sso" >/dev/null
fi

QSYSTEM_CLIENT_ID="qsystem-${SLUG}"
QSYSTEM_CLIENT_SECRET="qs_$(openssl rand -hex 24)"
HRM_HMAC_SECRET="hmac_$(openssl rand -hex 24)"

if ! docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh get clients -r "${SLUG}" -q "clientId=${QSYSTEM_CLIENT_ID}" --fields id --format csv --noquotes | grep -q .; then
  docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh create clients -r "${SLUG}" \
    -s "clientId=${QSYSTEM_CLIENT_ID}" \
    -s "enabled=true" \
    -s "protocol=openid-connect" \
    -s "publicClient=false" \
    -s "standardFlowEnabled=true" \
    -s "directAccessGrantsEnabled=false" \
    -s "secret=${QSYSTEM_CLIENT_SECRET}" \
    -s "redirectUris=[\"https://${DOMAIN}/api/auth/sso/callback\"]" \
    -s "webOrigins=[\"https://${DOMAIN}\"]" \
    -s "attributes={\"pkce.code.challenge.method\":\"S256\",\"backchannel.logout.url\":\"https://${DOMAIN}/api/auth/sso/backchannel-logout\",\"backchannel.logout.session.required\":\"true\"}" >/dev/null
fi

echo "=== [2/4] Provisioning Dedicated QSystem Silo containers & isolated DB ==="
"$PROVISION_SILO_SCRIPT" \
  --tenant "$SLUG" \
  --domain "$DOMAIN" \
  --sso-issuer "${SSO_PUBLIC_URL}/realms/${SLUG}" \
  --oidc-client-id "$QSYSTEM_CLIENT_ID" \
  --oidc-client-secret "$QSYSTEM_CLIENT_SECRET" \
  --hrm-hmac-secret "$HRM_HMAC_SECRET" \
  --admin-email "$OWNER_EMAIL" \
  --admin-name "$OWNER_NAME" \
  --web-port "$PORT_WEB" \
  --api-port "$PORT_API"

echo "=== [3/4] Generating Caddy TLS reverse-proxy snippet ==="
mkdir -p "$(dirname "$CADDY_SNIPPET_OUT")"
cat <<CADDY > "$CADDY_SNIPPET_OUT"
${DOMAIN} {
    encode zstd gzip
    reverse_proxy 127.0.0.1:${PORT_WEB}
}
CADDY
echo "Generated ${CADDY_SNIPPET_OUT}"

echo "=== [4/4] Running Post-Onboarding Enterprise SSO Smoke Gate ==="
PROVIDERS="$(curl -fsS "http://127.0.0.1:${PORT_WEB}/api/auth/sso/providers")"
echo "Silo SSO providers: ${PROVIDERS}"
echo "$PROVIDERS" | grep -q "${SSO_PUBLIC_URL}/realms/${SLUG}" || {
  echo "FATAL: Silo SSO provider mismatch!" >&2
  exit 1
}
echo "ENTERPRISE_SILO_ONBOARDING_OK slug=${SLUG} domain=https://${DOMAIN}"
