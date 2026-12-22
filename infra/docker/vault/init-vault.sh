#!/bin/sh
set -eu

export VAULT_ADDR="${VAULT_ADDR:-http://127.0.0.1:8200}"
export VAULT_TOKEN="${VAULT_DEV_ROOT_TOKEN_ID:-dev-root-token-change-me}"

echo "[vault-init] Checking KV v2 mount at secret/..."
if ! vault secrets list -format=json | grep -q '"secret/"'; then
  vault secrets enable -path=secret kv-v2
fi

echo "[vault-init] Writing management-api-policy..."
if [ -f /vault/policies/management-api-policy.hcl ]; then
  vault policy write management-api-policy /vault/policies/management-api-policy.hcl
else
  vault policy write management-api-policy - <<'EOF'
path "secret/data/sso/*" {
  capabilities = ["create", "read", "update", "delete", "list"]
}
path "secret/metadata/sso/*" {
  capabilities = ["read", "list", "delete"]
}
EOF
fi

echo "[vault-init] Enabling AppRole auth and configuring management-api role..."
if ! vault auth list -format=json | grep -q '"approle/"'; then
  vault auth enable approle
fi

vault write auth/approle/role/management-api \
  token_policies="management-api-policy" \
  token_ttl="1h" \
  token_max_ttl="4h"

echo "[vault-init] Seeding dev secrets idempotently..."
if ! vault kv get secret/sso/keycloak/admin >/dev/null 2>&1; then
  vault kv put secret/sso/keycloak/admin \
    client_id="admin-cli" \
    username="${KEYCLOAK_ADMIN:-kc_breakglass_admin}" \
    password="${KEYCLOAK_ADMIN_PASSWORD:-dev_kc_admin_change_me}"
fi

if ! vault kv get secret/sso/hrm/hmac >/dev/null 2>&1; then
  vault kv put secret/sso/hrm/hmac \
    signing_key="dev-hrm-hmac-signing-key-change-in-prod"
fi

if ! vault kv get secret/sso/platform/admin-portal >/dev/null 2>&1; then
  vault kv put secret/sso/platform/admin-portal \
    client_id="admin-portal" \
    client_secret="dev-admin-portal-secret-change-me"
fi

echo "[vault-init] Done."
