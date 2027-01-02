#!/usr/bin/env bash
# End-to-End 1-Command Dedicated Silo Enterprise Onboarding Orchestrator (Enterprise #2, #3, ...)
# Automates:
#   1. Isolated Keycloak realm + confidential PKCE S256 OIDC client (JSON passed via stdin)
#   2. Dedicated QSystem Silo stack (PostgreSQL + Redis + RustFS + Meilisearch + API + Worker + Web) via provision-silo.sh
#   3. Caddy reverse-proxy route snippet aligned with docker-compose.silo.yml network aliases
#   4. Post-Onboarding Enterprise SSO Smoke Gate (via container loopback, no host ports required)
#
# Note: Management DB tenant registration, Vault secrets, and tenant_hrm_configs
# must be provisioned via SSO Management API / Admin Portal separately.
#
# Usage:
#   ./onboard-enterprise-silo.sh \
#     --slug cty-c \
#     --name "Cong Ty C" \
#     --domain cty-c.qsystem.vn \
#     --owner-email ceo@cty-c.vn \
#     --owner-name "Nguyen Van C" \
#     [--modules "qhrm,qtask,qcrm"] [--dry-run]
set -euo pipefail

SLUG=""
DISPLAY_NAME=""
DOMAIN=""
OWNER_EMAIL=""
OWNER_NAME="Company Owner"
MODULES="qhrm,qtask,qcrm,qsocial"
DRY_RUN=0

while [ $# -gt 0 ]; do
  case "$1" in
    --slug) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; SLUG="$2"; shift 2 ;;
    --name) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; DISPLAY_NAME="$2"; shift 2 ;;
    --domain) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; DOMAIN="$2"; shift 2 ;;
    --owner-email) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; OWNER_EMAIL="$2"; shift 2 ;;
    --owner-name) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; OWNER_NAME="$2"; shift 2 ;;
    --modules) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; MODULES="$2"; shift 2 ;;
    --dry-run) DRY_RUN=1; shift ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done

if [ -z "$SLUG" ] || [ -z "$DISPLAY_NAME" ] || [ -z "$DOMAIN" ] || [ -z "$OWNER_EMAIL" ]; then
  echo "Usage: $0 --slug <slug> --name <display> --domain <fqdn> --owner-email <email> [--owner-name <name>] [--modules <list>] [--dry-run]" >&2
  exit 2
fi

if ! [[ "$SLUG" =~ ^[a-z0-9][a-z0-9-]{1,48}$ ]]; then
  echo "ERROR: Invalid tenant slug '${SLUG}'. Must match ^[a-z0-9][a-z0-9-]{1,48}$." >&2
  exit 2
fi

if ! [[ "$DOMAIN" =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]*[a-zA-Z0-9]$ ]]; then
  echo "ERROR: Invalid domain '${DOMAIN}'." >&2
  exit 2
fi

SSO_PUBLIC_URL="${SSO_PUBLIC_URL:-https://sso.qtsgroup.vn}"
PROVISION_SILO_SCRIPT="${PROVISION_SILO_SCRIPT:-/home/dev/QSystem/qsystem-packages/infra/silo/provision-silo.sh}"
CADDY_SNIPPET_OUT="/home/dev/QSystem/silos/${SLUG}/Caddyfile.${SLUG}.snippet"
QSYSTEM_CLIENT_ID="${SLUG}-qsystem-prod"

echo "=== Enterprise Dedicated Silo Onboarding Plan ==="
echo "  Tenant Slug  : ${SLUG}"
echo "  Display Name : ${DISPLAY_NAME}"
echo "  App Domain   : https://${DOMAIN}"
echo "  OIDC Client  : ${QSYSTEM_CLIENT_ID}"
echo "  SSO Issuer   : ${SSO_PUBLIC_URL}/realms/${SLUG}"
echo "  Company Owner: ${OWNER_EMAIL} (${OWNER_NAME})"
echo "  Modules      : ${MODULES}"

if [ "$DRY_RUN" -eq 1 ]; then
  echo "[DRY-RUN] Validation passed. No infrastructure mutated."
  exit 0
fi

if [ ! -x "$PROVISION_SILO_SCRIPT" ]; then
  echo "ERROR: Silo provisioner not found/executable at ${PROVISION_SILO_SCRIPT}" >&2
  exit 1
fi

KCADM_CFG="/tmp/kcadm-onboard-${SLUG}.config"
cleanup_kcadm() {
  docker exec sso-keycloak rm -f "$KCADM_CFG" >/dev/null 2>&1 || true
}
trap cleanup_kcadm EXIT

echo "=== [1/4] Provisioning isolated Keycloak realm '${SLUG}' + PKCE OIDC client ==="
docker exec sso-keycloak sh -c "/opt/keycloak/bin/kcadm.sh config credentials \
  --config '${KCADM_CFG}' \
  --server http://localhost:8080 --realm master \
  --user \"\$KC_BOOTSTRAP_ADMIN_USERNAME\" --password \"\$KC_BOOTSTRAP_ADMIN_PASSWORD\"" >/dev/null

if ! docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh get "realms/${SLUG}" --config "$KCADM_CFG" >/dev/null 2>&1; then
  docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh create realms --config "$KCADM_CFG" \
    -s "realm=${SLUG}" -s "enabled=true" -s "displayName=${DISPLAY_NAME}" \
    -s "loginTheme=enterprise-sso" >/dev/null
fi

QSYSTEM_CLIENT_SECRET="qs_$(openssl rand -hex 24)"
HRM_HMAC_SECRET="hmac_$(openssl rand -hex 24)"

# Pass client secret via JSON stdin (-f -) so it is never exposed in process arguments (ps/argv).
if ! docker exec sso-keycloak /opt/keycloak/bin/kcadm.sh get clients -r "${SLUG}" --config "$KCADM_CFG" \
    -q "clientId=${QSYSTEM_CLIENT_ID}" --fields id --format csv --noquotes | grep -q .; then
  cat <<JSON | docker exec -i sso-keycloak /opt/keycloak/bin/kcadm.sh create clients -r "${SLUG}" --config "$KCADM_CFG" -f - >/dev/null
{
  "clientId": "${QSYSTEM_CLIENT_ID}",
  "enabled": true,
  "protocol": "openid-connect",
  "publicClient": false,
  "standardFlowEnabled": true,
  "directAccessGrantsEnabled": false,
  "secret": "${QSYSTEM_CLIENT_SECRET}",
  "redirectUris": ["https://${DOMAIN}/api/auth/sso/callback"],
  "webOrigins": ["https://${DOMAIN}"],
  "attributes": {
    "pkce.code.challenge.method": "S256",
    "backchannel.logout.url": "https://${DOMAIN}/api/auth/sso/backchannel-logout",
    "backchannel.logout.session.required": "true"
  }
}
JSON
fi

echo "=== [2/4] Provisioning Dedicated QSystem Silo containers & isolated DB ==="
"$PROVISION_SILO_SCRIPT" \
  "$SLUG" \
  "$DOMAIN" \
  --client-secret "$QSYSTEM_CLIENT_SECRET" \
  --hmac-secret "$HRM_HMAC_SECRET" \
  --admin-email "$OWNER_EMAIL" \
  --admin-name "$OWNER_NAME"

echo "=== [3/4] Generating Caddy TLS reverse-proxy snippet ==="
mkdir -p "$(dirname "$CADDY_SNIPPET_OUT")"
cat <<CADDY > "$CADDY_SNIPPET_OUT"
${DOMAIN} {
    encode zstd gzip
    handle /socket.io* {
        reverse_proxy qsystem-${SLUG}-api:3001 {
            transport http {
                read_timeout 3600s
            }
        }
    }
    handle /api/notifications/stream {
        reverse_proxy qsystem-${SLUG}-web:3000 {
            flush_interval -1
            header_up X-Request-Id {http.request.uuid}
            transport http {
                read_timeout 3600s
            }
        }
    }
    handle {
        reverse_proxy qsystem-${SLUG}-web:3000 {
            header_up X-Request-Id {http.request.uuid}
        }
    }
}
CADDY
echo "Generated ${CADDY_SNIPPET_OUT}"

echo "=== [4/4] Running Post-Onboarding Enterprise SSO Smoke Gate ==="
WEB_CONTAINER="qsystem-${SLUG}-web-1"
PROVIDERS="$(docker exec "$WEB_CONTAINER" node -e "fetch('http://127.0.0.1:3000/api/auth/sso/providers').then(async r=>{if(!r.ok)process.exit(1);console.log(await r.text())}).catch(()=>process.exit(1))")"
echo "Silo SSO providers: ${PROVIDERS}"
echo "$PROVIDERS" | grep -Fq "${SSO_PUBLIC_URL}/realms/${SLUG}" || {
  echo "FATAL: Silo SSO provider mismatch!" >&2
  exit 1
}
echo "ENTERPRISE_SILO_ONBOARDING_OK slug=${SLUG} domain=https://${DOMAIN}"
