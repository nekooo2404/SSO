#!/usr/bin/env bash
# Provision a completely isolated Dedicated/Silo QSystem instance for a new enterprise.
# Usage:
#   ./provision-silo.sh <tenant_slug> <domain> [--sso-app-id <uuid>] [--client-secret <val>] [--hmac-secret <val>] [--admin-email <email>] [--admin-name <name>] [--register-caddy]
set -euo pipefail

if [ $# -lt 2 ]; then
  echo "Usage: $0 <tenant_slug> <domain> [--sso-app-id <uuid>] [--client-secret <val>] [--hmac-secret <val>] [--admin-email <email>] [--admin-name <name>] [--register-caddy]" >&2
  exit 2
fi

TENANT_SLUG="$1"
SILO_DOMAIN="$2"
shift 2

if ! [[ "$TENANT_SLUG" =~ ^[a-z0-9][a-z0-9-]{1,48}$ ]] || [ "$TENANT_SLUG" = "platform" ] || [ "$TENANT_SLUG" = "master" ]; then
  echo "ERROR: Invalid tenant_slug '$TENANT_SLUG'. Must match ^[a-z0-9][a-z0-9-]{1,48}$ and not be platform/master." >&2
  exit 2
fi

SSO_APP_ID=""
OIDC_CLIENT_SECRET=""
HRM_HMAC_SECRET=""
ADMIN_EMAIL=""
ADMIN_NAME="Enterprise Admin"
REGISTER_CADDY="false"
SSO_PUBLIC_DOMAIN="${SSO_PUBLIC_DOMAIN:-sso.qtsgroup.vn}"
SILO_ROOT="${SILO_ROOT:-/home/dev/QSystem/silos}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SHARED_HRM_CLIENT_SECRET_FILE="${SHARED_HRM_CLIENT_SECRET_FILE:-/home/dev/QSystem/qsystem-packages/infra/deploy-192.168.1.102/secrets/sso_hrm_client_secret}"
CADDYFILE_PATH="${CADDYFILE_PATH:-/home/dev/QSystem/qsystem-packages/infra/deploy-192.168.1.102/Caddyfile}"

while [ $# -gt 0 ]; do
  case "$1" in
    --sso-app-id) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; SSO_APP_ID="$2"; shift 2 ;;
    --client-secret) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; OIDC_CLIENT_SECRET="$2"; shift 2 ;;
    --hmac-secret) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; HRM_HMAC_SECRET="$2"; shift 2 ;;
    --admin-email) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; ADMIN_EMAIL="$2"; shift 2 ;;
    --admin-name) [ $# -ge 2 ] || { echo "ERROR: Missing value for $1" >&2; exit 2; }; ADMIN_NAME="$2"; shift 2 ;;
    --register-caddy) REGISTER_CADDY="true"; shift 1 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done

if [ -z "$SSO_APP_ID" ]; then
  SSO_APP_ID="$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)"
fi

SILO_DIR="${SILO_ROOT}/${TENANT_SLUG}"
SECRETS_DIR="${SILO_DIR}/secrets"
mkdir -p "$SECRETS_DIR"
chmod 700 "$SECRETS_DIR"

gen_hex() { openssl rand -hex "$1" | tr -d '\r\n'; }

umask 077
[ -f "$SECRETS_DIR/postgres_password" ] || gen_hex 24 > "$SECRETS_DIR/postgres_password"
[ -f "$SECRETS_DIR/app_db_password" ] || gen_hex 24 > "$SECRETS_DIR/app_db_password"
[ -f "$SECRETS_DIR/worker_db_password" ] || gen_hex 24 > "$SECRETS_DIR/worker_db_password"
[ -f "$SECRETS_DIR/jwt_secret" ] || gen_hex 32 > "$SECRETS_DIR/jwt_secret"
[ -f "$SECRETS_DIR/metrics_auth_token" ] || gen_hex 32 > "$SECRETS_DIR/metrics_auth_token"
[ -f "$SECRETS_DIR/s3_access_key" ] || echo -n "qs-${TENANT_SLUG}" > "$SECRETS_DIR/s3_access_key"
[ -f "$SECRETS_DIR/s3_secret_key" ] || gen_hex 32 > "$SECRETS_DIR/s3_secret_key"
[ -f "$SECRETS_DIR/meili_master_key" ] || gen_hex 32 > "$SECRETS_DIR/meili_master_key"

PG_PASS="$(cat "$SECRETS_DIR/postgres_password")"
APP_PASS="$(cat "$SECRETS_DIR/app_db_password")"
WRK_PASS="$(cat "$SECRETS_DIR/worker_db_password")"

echo -n "postgresql://qsystem:${PG_PASS}@silo-${TENANT_SLUG}-postgres:5432/qsystem?schema=public" > "$SECRETS_DIR/rls_owner_url"
echo -n "postgresql://qsystem_app:${APP_PASS}@silo-${TENANT_SLUG}-postgres:5432/qsystem?schema=public" > "$SECRETS_DIR/database_url"
echo -n "postgresql://qsystem_worker:${WRK_PASS}@silo-${TENANT_SLUG}-postgres:5432/qsystem?schema=public" > "$SECRETS_DIR/worker_database_url"

if [ -n "$OIDC_CLIENT_SECRET" ]; then
  echo -n "$OIDC_CLIENT_SECRET" > "$SECRETS_DIR/sso_client_secret"
elif [ ! -f "$SECRETS_DIR/sso_client_secret" ]; then
  gen_hex 24 > "$SECRETS_DIR/sso_client_secret"
fi

if [ -n "$HRM_HMAC_SECRET" ]; then
  echo -n "$HRM_HMAC_SECRET" > "$SECRETS_DIR/sso_hrm_hmac_secret"
elif [ ! -f "$SECRETS_DIR/sso_hrm_hmac_secret" ]; then
  gen_hex 32 > "$SECRETS_DIR/sso_hrm_hmac_secret"
fi

if [ -f "$SHARED_HRM_CLIENT_SECRET_FILE" ]; then
  cp -f "$SHARED_HRM_CLIENT_SECRET_FILE" "$SECRETS_DIR/sso_hrm_client_secret"
elif [ ! -f "$SECRETS_DIR/sso_hrm_client_secret" ]; then
  echo "ERROR: Missing $SHARED_HRM_CLIENT_SECRET_FILE (Vault hrm-sync-client secret)." >&2
  exit 1
fi

# Directory is 0700 (blocks all other host users); files are 0644 so non-root container UIDs
# (rustfs, node, postgres) mounted inside /run/secrets/* can read them without host GID mapping.
chmod 700 "$SECRETS_DIR"
chmod 644 "$SECRETS_DIR"/*

if [ -z "${SSO_RABBITMQ_URL:-}" ] && [ -f /home/dev/SSO/infra/docker/.env ]; then
  _RB_USER="$(grep -E '^RABBITMQ_DEFAULT_USER=' /home/dev/SSO/infra/docker/.env | head -n1 | cut -d= -f2- || true)"
  _RB_PASS="$(grep -E '^RABBITMQ_DEFAULT_PASS=' /home/dev/SSO/infra/docker/.env | head -n1 | cut -d= -f2- || true)"
  if [ -n "$_RB_USER" ] && [ -n "$_RB_PASS" ]; then
    SSO_RABBITMQ_URL="amqp://${_RB_USER}:${_RB_PASS}@sso-rabbitmq:5672/"
  fi
fi

cat <<EOF > "$SILO_DIR/.env"
TENANT_SLUG=${TENANT_SLUG}
SILO_DOMAIN=${SILO_DOMAIN}
SSO_PUBLIC_DOMAIN=${SSO_PUBLIC_DOMAIN}
OIDC_CLIENT_ID=${TENANT_SLUG}-qsystem-prod
SSO_APP_ID=${SSO_APP_ID}
SILO_SECRETS_DIR=${SECRETS_DIR}
SSO_RABBITMQ_URL=${SSO_RABBITMQ_URL:-}
BREAK_GLASS_EMAILS=${ADMIN_EMAIL:-superadmin@qtsgroup.vn}
EOF

PROJECT="qsystem-${TENANT_SLUG}"
echo "=== [1/5] Starting isolated Postgres & running QSystem migrations (${PROJECT}) ==="
docker compose -p "$PROJECT" --env-file "$SILO_DIR/.env" -f "$SCRIPT_DIR/docker-compose.silo.yml" up -d postgres

sql_escape() {
  printf '%s' "${1//\'/\'\'}"
}

APP_PASS_SQL="$(sql_escape "$APP_PASS")"
WRK_PASS_SQL="$(sql_escape "$WRK_PASS")"
ADMIN_EMAIL_SQL="$(sql_escape "$ADMIN_EMAIL")"
ADMIN_NAME_SQL="$(sql_escape "$ADMIN_NAME")"

PG_CONTAINER="${PROJECT}-postgres-1"
PG_READY=0
for i in $(seq 1 30); do
  if docker exec "$PG_CONTAINER" pg_isready -U qsystem -d qsystem >/dev/null 2>&1; then
    PG_READY=1
    break
  fi
  sleep 1
done
if [ "$PG_READY" -ne 1 ]; then
  echo "ERROR: ${PG_CONTAINER} failed to become ready within 30s" >&2
  docker logs --tail 40 "$PG_CONTAINER" >&2 || true
  exit 1
fi

docker compose -p "$PROJECT" --env-file "$SILO_DIR/.env" -f "$SCRIPT_DIR/docker-compose.silo.yml" run --rm migrate

echo "=== [2/5] Syncing RLS DB role passwords & installing SSO HRM functions (${PG_CONTAINER}) ==="
docker exec -i "$PG_CONTAINER" psql -v ON_ERROR_STOP=1 -U qsystem -d qsystem <<SQL
DO \$\$
BEGIN
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'qsystem_app') THEN
    CREATE ROLE qsystem_app LOGIN PASSWORD '${APP_PASS_SQL}' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
  ELSE
    ALTER ROLE qsystem_app WITH LOGIN PASSWORD '${APP_PASS_SQL}';
  END IF;
  IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'qsystem_worker') THEN
    CREATE ROLE qsystem_worker LOGIN PASSWORD '${WRK_PASS_SQL}' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
  ELSE
    ALTER ROLE qsystem_worker WITH LOGIN PASSWORD '${WRK_PASS_SQL}';
  END IF;
END \$\$;
GRANT USAGE ON SCHEMA public TO qsystem_app, qsystem_worker;

CREATE OR REPLACE FUNCTION sso_hrm_employee_directory(
  p_user_id text DEFAULT NULL,
  p_tenant_slug text DEFAULT '${TENANT_SLUG}'
)
RETURNS TABLE (
  user_id text,
  employee_code text,
  email text,
  full_name text,
  status text,
  legal_hold boolean,
  source_version bigint,
  sso_issuer text,
  sso_subject text,
  sso_tenant_slug text
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS \$\$
  SELECT
    u.id AS user_id,
    COALESCE(NULLIF(BTRIM(p.employee_code), ''), 'QS-' || u.id) AS employee_code,
    LOWER(BTRIM(u.email)) AS email,
    BTRIM(u.name) AS full_name,
    u.status AS status,
    u.legal_hold AS legal_hold,
    GREATEST(
      1::bigint,
      FLOOR(EXTRACT(EPOCH FROM u.updated_at) * 1000)::bigint,
      COALESCE(FLOOR(EXTRACT(EPOCH FROM p.updated_at) * 1000)::bigint, 0::bigint)
    ) AS source_version,
    l.issuer AS sso_issuer,
    l.subject AS sso_subject,
    l.tenant_slug AS sso_tenant_slug
  FROM users u
  LEFT JOIN hrm_employee_profiles p ON p.user_id = u.id
  LEFT JOIN LATERAL (
    SELECT sil.issuer, sil.subject, sil.tenant_slug
    FROM sso_identity_links sil
    WHERE sil.user_id = u.id
      AND sil.tenant_slug = COALESCE(NULLIF(BTRIM(p_tenant_slug), ''), '${TENANT_SLUG}')
    ORDER BY sil.updated_at DESC
    LIMIT 1
  ) l ON TRUE
  WHERE (p_user_id IS NULL OR u.id = p_user_id)
  ORDER BY u.created_at ASC;
\$\$;

CREATE OR REPLACE FUNCTION sso_hrm_upsert_identity_link(
  p_user_id text,
  p_employee_code text,
  p_issuer text,
  p_subject text,
  p_tenant_slug text,
  p_source_version bigint DEFAULT 1
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS \$\$
BEGIN
  IF p_user_id IS NULL OR p_issuer IS NULL OR p_subject IS NULL THEN
    RETURN;
  END IF;
  INSERT INTO sso_identity_links (
    id, issuer, subject, user_id, tenant_slug,
    last_event_version, sso_disabled, tenant_disabled, app_detached,
    created_at, updated_at
  )
  VALUES (
    'sso-link-' || md5(p_issuer || '|' || p_subject),
    p_issuer,
    p_subject,
    p_user_id,
    COALESCE(NULLIF(BTRIM(p_tenant_slug), ''), '${TENANT_SLUG}'),
    GREATEST(1::bigint, COALESCE(p_source_version, 1::bigint)),
    false,
    false,
    false,
    NOW(),
    NOW()
  )
  ON CONFLICT (issuer, subject) DO UPDATE SET
    user_id = EXCLUDED.user_id,
    tenant_slug = EXCLUDED.tenant_slug,
    last_event_version = GREATEST(sso_identity_links.last_event_version, EXCLUDED.last_event_version),
    updated_at = NOW();

  IF p_employee_code IS NOT NULL AND BTRIM(p_employee_code) <> '' THEN
    INSERT INTO hrm_employee_profiles (id, user_id, employee_code, dependents_count, created_at, updated_at)
    VALUES ('hrm-prof-' || md5(p_user_id), p_user_id, BTRIM(p_employee_code), 0, NOW(), NOW())
    ON CONFLICT (user_id) DO UPDATE SET
      employee_code = COALESCE(NULLIF(BTRIM(hrm_employee_profiles.employee_code), ''), EXCLUDED.employee_code),
      updated_at = NOW()
    WHERE hrm_employee_profiles.employee_code IS NULL OR BTRIM(hrm_employee_profiles.employee_code) = '';
  END IF;
END;
\$\$;

CREATE OR REPLACE FUNCTION sso_entitlement_sync_user(
  p_issuer text,
  p_subject text,
  p_employee_code text,
  p_email text,
  p_full_name text,
  p_status text,
  p_role text,
  p_tenant_slug text DEFAULT '${TENANT_SLUG}'
)
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS \$\$
DECLARE
  v_user_id text;
  v_email text := LOWER(BTRIM(COALESCE(p_email, '')));
  v_name text := COALESCE(NULLIF(BTRIM(p_full_name), ''), v_email);
  v_role text := CASE UPPER(BTRIM(COALESCE(p_role, 'EMPLOYEE')))
    WHEN 'DIRECTOR' THEN 'DIRECTOR'
    WHEN 'MANAGER' THEN 'MANAGER'
    WHEN 'HR' THEN 'HR'
    WHEN 'ACCOUNTANT' THEN 'ACCOUNTANT'
    WHEN 'WAREHOUSE' THEN 'WAREHOUSE'
    WHEN 'BUYER' THEN 'BUYER'
    WHEN 'ASSET_MANAGER' THEN 'ASSET_MANAGER'
    WHEN 'MARKETER' THEN 'MARKETER'
    ELSE 'EMPLOYEE'
  END;
  v_status text := CASE WHEN UPPER(BTRIM(COALESCE(p_status, 'ACTIVE'))) = 'ACTIVE' THEN 'ACTIVE' ELSE 'INACTIVE' END;
BEGIN
  IF v_email = '' OR p_issuer IS NULL OR p_subject IS NULL THEN
    RETURN NULL;
  END IF;

  SELECT sil.user_id INTO v_user_id
  FROM sso_identity_links sil
  WHERE sil.issuer = p_issuer AND sil.subject = p_subject
  LIMIT 1;

  IF v_user_id IS NULL THEN
    SELECT u.id INTO v_user_id FROM users u WHERE LOWER(u.email) = v_email LIMIT 1;
  END IF;

  IF v_user_id IS NULL THEN
    INSERT INTO tenants (id, slug, name, status, created_at, updated_at)
    VALUES ('qsystem-default', COALESCE(NULLIF(BTRIM(p_tenant_slug), ''), '${TENANT_SLUG}'), COALESCE(NULLIF(BTRIM(p_tenant_slug), ''), '${TENANT_SLUG}'), 'ACTIVE', NOW(), NOW())
    ON CONFLICT (id) DO NOTHING;

    v_user_id := 'sso-u-' || md5(p_issuer || '|' || p_subject);
    INSERT INTO users (id, email, name, password_hash, role, status, tenant_id, created_at, updated_at, legal_hold)
    VALUES (v_user_id, v_email, v_name, 'sso-only-managed', v_role::"Role", v_status, 'qsystem-default', NOW(), NOW(), false)
    ON CONFLICT (email) DO UPDATE SET
      name = EXCLUDED.name,
      role = EXCLUDED.role,
      status = EXCLUDED.status,
      updated_at = NOW()
    RETURNING id INTO v_user_id;
  ELSE
    UPDATE users
    SET name = v_name,
        email = v_email,
        role = v_role::"Role",
        status = v_status,
        updated_at = NOW()
    WHERE id = v_user_id;
  END IF;

  PERFORM sso_hrm_upsert_identity_link(v_user_id, p_employee_code, p_issuer, p_subject, p_tenant_slug, 1);
  RETURN v_user_id;
END;
\$\$;

GRANT EXECUTE ON FUNCTION sso_hrm_employee_directory(text, text) TO qsystem_app, qsystem_worker;
GRANT EXECUTE ON FUNCTION sso_hrm_upsert_identity_link(text, text, text, text, text, bigint) TO qsystem_app, qsystem_worker;
GRANT EXECUTE ON FUNCTION sso_entitlement_sync_user(text, text, text, text, text, text, text, text) TO qsystem_app, qsystem_worker;
SQL

if [ -n "$ADMIN_EMAIL" ]; then
  echo "=== [3/5] Bootstrapping initial HRM director record (${ADMIN_EMAIL}) ==="
  docker exec -i "$PG_CONTAINER" psql -v ON_ERROR_STOP=1 -U qsystem -d qsystem <<SQL
INSERT INTO tenants (id, slug, name, status, created_at, updated_at)
VALUES ('qsystem-default', '${TENANT_SLUG}', '${TENANT_SLUG}', 'ACTIVE', NOW(), NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO users (id, email, name, password_hash, role, status, tenant_id, created_at, updated_at, legal_hold)
VALUES ('user-director-${TENANT_SLUG}', LOWER('${ADMIN_EMAIL_SQL}'), '${ADMIN_NAME_SQL}', 'sso-only-managed', 'DIRECTOR', 'ACTIVE', 'qsystem-default', NOW(), NOW(), false)
ON CONFLICT (email) DO NOTHING;

INSERT INTO hrm_employee_profiles (id, user_id, employee_code, dependents_count, created_at, updated_at)
SELECT 'hrm-prof-dir-${TENANT_SLUG}', id, 'NV-DIR-001', 0, NOW(), NOW()
FROM users WHERE email = LOWER('${ADMIN_EMAIL_SQL}')
ON CONFLICT (user_id) DO NOTHING;
SQL
fi

echo "=== [4/5] Starting full Silo stack (${PROJECT}) ==="
docker compose -p "$PROJECT" --env-file "$SILO_DIR/.env" -f "$SCRIPT_DIR/docker-compose.silo.yml" up -d

API_CONTAINER="${PROJECT}-api-1"
for i in $(seq 1 45); do
  st="$(docker inspect -f '{{.State.Health.Status}}' "$API_CONTAINER" 2>/dev/null || echo starting)"
  echo "health tick=$i ${API_CONTAINER}=$st"
  if [ "$st" = "healthy" ]; then break; fi
  sleep 2
done
if [ "$st" != "healthy" ]; then
  echo "ERROR: ${API_CONTAINER} failed to become healthy" >&2
  docker logs --tail 40 "$API_CONTAINER" >&2
  exit 1
fi

echo "=== [5/5] Silo provisioning complete ==="
echo "Project       : ${PROJECT}"
echo "Internal API  : http://qsystem-${TENANT_SLUG}-api:3001"
echo "Internal Web  : http://qsystem-${TENANT_SLUG}-web:3000"
echo "Public Domain : https://${SILO_DOMAIN}"
echo "RabbitMQ Queue: sso.app.qsystem.${TENANT_SLUG}.events (bound to ${TENANT_SLUG}.#)"
echo "Secrets Dir   : ${SECRETS_DIR}"

if [ "$REGISTER_CADDY" = "true" ] && [ -f "$CADDYFILE_PATH" ]; then
  if ! grep -Fq "${SILO_DOMAIN} {" "$CADDYFILE_PATH"; then
    cat <<CADDY >> "$CADDYFILE_PATH"

# Dedicated QSystem Silo: ${TENANT_SLUG}
${SILO_DOMAIN} {
	encode zstd gzip
	handle /socket.io* {
		reverse_proxy qsystem-${TENANT_SLUG}-api:3001 {
			transport http {
				read_timeout 3600s
			}
		}
	}
	handle /api/notifications/stream {
		reverse_proxy qsystem-${TENANT_SLUG}-web:3000 {
			flush_interval -1
			header_up X-Request-Id {http.request.uuid}
			transport http {
				read_timeout 3600s
			}
		}
	}
	handle {
		reverse_proxy qsystem-${TENANT_SLUG}-web:3000 {
			header_up X-Request-Id {http.request.uuid}
		}
	}
}
CADDY
    docker exec infra-caddy-1 caddy reload --config /etc/caddy/Caddyfile
    echo "[OK] Registered ${SILO_DOMAIN} in Caddy and reloaded."
  else
    echo "[SKIP] ${SILO_DOMAIN} already exists in Caddyfile."
  fi
fi
