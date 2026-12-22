-- Create isolated roles and databases so NO app or management service can access Keycloak DB.
CREATE ROLE kc_user LOGIN PASSWORD 'dev_kc_db_change_me';
CREATE ROLE mgmt_user LOGIN PASSWORD 'dev_mgmt_db_change_me';
CREATE ROLE erp_user LOGIN PASSWORD 'dev_erp_db_change_me';
CREATE ROLE crm_user LOGIN PASSWORD 'dev_crm_db_change_me';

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
