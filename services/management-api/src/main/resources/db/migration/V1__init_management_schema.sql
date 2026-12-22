-- Enterprise SSO Management Plane Initial Schema (PostgreSQL 16 & H2 PostgreSQL-mode compatible)

CREATE TABLE tenants (
    id UUID PRIMARY KEY,
    slug VARCHAR(64) NOT NULL UNIQUE,
    display_name VARCHAR(255) NOT NULL,
    isolation_mode VARCHAR(32) NOT NULL,
    issuer_url VARCHAR(512) NOT NULL,
    keycloak_endpoint VARCHAR(512),
    vault_secret_path VARCHAR(512),
    status VARCHAR(32) NOT NULL,
    legal_hold BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    tombstone_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE admin_bindings (
    id UUID PRIMARY KEY,
    issuer VARCHAR(512) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL,
    tenant_id UUID REFERENCES tenants(id),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_admin_bindings_issuer_subject_tenant UNIQUE NULLS NOT DISTINCT (issuer, subject, tenant_id)
);

CREATE TABLE applications (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    app_code VARCHAR(64) NOT NULL,
    environment VARCHAR(16) NOT NULL,
    client_id VARCHAR(128) NOT NULL UNIQUE,
    display_name VARCHAR(255) NOT NULL,
    owner_email VARCHAR(255) NOT NULL,
    fqdn VARCHAR(255) NOT NULL,
    redirect_uris TEXT NOT NULL,
    logout_uri VARCHAR(512),
    backchannel_logout_uri VARCHAR(512),
    probe_exempt_na BOOLEAN NOT NULL DEFAULT FALSE,
    secret_handed_off BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL,
    vault_secret_path VARCHAR(512),
    version BIGINT NOT NULL DEFAULT 0,
    tombstone_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_applications_tenant_code_env UNIQUE (tenant_id, app_code, environment)
);

CREATE TABLE app_ip_configs (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL REFERENCES applications(id),
    config_version INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    service_cidrs TEXT NOT NULL,
    egress_cidrs TEXT,
    port INT NOT NULL,
    health_path VARCHAR(255),
    shared_vip_approved BOOLEAN NOT NULL DEFAULT FALSE,
    probe_status VARCHAR(32) NOT NULL,
    probe_attempts INT NOT NULL DEFAULT 0,
    probe_last_error TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE identity_records (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    employee_code VARCHAR(128) NOT NULL,
    issuer VARCHAR(512) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    full_name VARCHAR(255) NOT NULL,
    identity_source VARCHAR(32) NOT NULL,
    source_version BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL,
    legal_hold BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_identity_records_tenant_emp UNIQUE (tenant_id, employee_code),
    CONSTRAINT uq_identity_records_iss_sub UNIQUE (issuer, subject)
);

CREATE TABLE approval_requests (
    id UUID PRIMARY KEY,
    operation_id VARCHAR(128) NOT NULL UNIQUE,
    action_type VARCHAR(64) NOT NULL,
    tenant_id UUID,
    target_id VARCHAR(128),
    payload_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    requester_iss VARCHAR(512) NOT NULL,
    requester_sub VARCHAR(255) NOT NULL,
    approver_iss VARCHAR(512),
    approver_sub VARCHAR(255),
    decision_reason TEXT,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE operations (
    operation_id VARCHAR(128) PRIMARY KEY,
    action_type VARCHAR(64) NOT NULL,
    tenant_id UUID,
    target_id VARCHAR(128),
    status VARCHAR(32) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 5,
    last_error TEXT,
    payload_json TEXT,
    correlation_id VARCHAR(128),
    next_retry_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    event_id VARCHAR(128) NOT NULL UNIQUE,
    tenant_id UUID NOT NULL,
    tenant_slug VARCHAR(64) NOT NULL,
    issuer VARCHAR(512) NOT NULL,
    subject VARCHAR(255),
    event_type VARCHAR(64) NOT NULL,
    event_version BIGINT NOT NULL DEFAULT 1,
    payload_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE event_deliveries (
    id UUID PRIMARY KEY,
    event_id VARCHAR(128) NOT NULL,
    application_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL,
    acked_at TIMESTAMP WITH TIME ZONE,
    attempts INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_event_deliveries_event_app UNIQUE (event_id, application_id)
);

CREATE TABLE audit_logs (
    id UUID PRIMARY KEY,
    correlation_id VARCHAR(128),
    operation_id VARCHAR(128),
    actor_iss VARCHAR(512),
    actor_sub VARCHAR(255),
    tenant_id UUID,
    action VARCHAR(64) NOT NULL,
    target_type VARCHAR(64) NOT NULL,
    target_id VARCHAR(128),
    outcome VARCHAR(32) NOT NULL,
    details_json TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_admin_bindings_lookup ON admin_bindings (issuer, subject, active);
CREATE INDEX idx_app_ip_configs_app_status ON app_ip_configs (application_id, status);
CREATE INDEX idx_approval_requests_status_tenant ON approval_requests (status, tenant_id);
CREATE INDEX idx_operations_status_retry ON operations (status, next_retry_at);
CREATE INDEX idx_outbox_events_status_retry ON outbox_events (status, next_retry_at);
CREATE INDEX idx_audit_logs_correlation ON audit_logs (correlation_id);
CREATE INDEX idx_audit_logs_tenant_created ON audit_logs (tenant_id, created_at);
