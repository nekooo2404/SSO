#!/bin/sh
set -eu

# Create isolated roles and databases from env vars so .env overrides stay consistent
# and NO app or management service can connect to Keycloak DB.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "postgres" \
  -v kc_pass="${KC_DB_PASSWORD:-dev_kc_db_change_me}" \
  -v mgmt_pass="${MGMT_DB_PASSWORD:-dev_mgmt_db_change_me}" \
  -v erp_pass="${ERP_DB_PASSWORD:-dev_erp_db_change_me}" \
  -v crm_pass="${CRM_DB_PASSWORD:-dev_crm_db_change_me}" <<'EOSQL'
CREATE ROLE kc_user LOGIN PASSWORD :'kc_pass';
CREATE ROLE mgmt_user LOGIN PASSWORD :'mgmt_pass';
CREATE ROLE erp_user LOGIN PASSWORD :'erp_pass';
CREATE ROLE crm_user LOGIN PASSWORD :'crm_pass';

CREATE DATABASE keycloak OWNER kc_user;
CREATE DATABASE management OWNER mgmt_user;
CREATE DATABASE demo_erp OWNER erp_user;
CREATE DATABASE demo_crm OWNER crm_user;

REVOKE CONNECT ON DATABASE keycloak FROM PUBLIC;
REVOKE CONNECT ON DATABASE management FROM PUBLIC;
REVOKE CONNECT ON DATABASE demo_erp FROM PUBLIC;
REVOKE CONNECT ON DATABASE demo_crm FROM PUBLIC;

GRANT CONNECT ON DATABASE keycloak TO kc_user;
GRANT CONNECT ON DATABASE management TO mgmt_user;
GRANT CONNECT ON DATABASE demo_erp TO erp_user;
GRANT CONNECT ON DATABASE demo_crm TO crm_user;
EOSQL
