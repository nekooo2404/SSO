-- Demo CRM Pilot Application Initial Schema (PostgreSQL 16 & H2 PostgreSQL-mode compatible)

CREATE TABLE crm_local_users (
    id UUID PRIMARY KEY,
    issuer VARCHAR(512) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    tenant_slug VARCHAR(64) NOT NULL,
    email VARCHAR(255),
    full_name VARCHAR(255),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    tenant_active BOOLEAN NOT NULL DEFAULT TRUE,
    is_crm_admin BOOLEAN NOT NULL DEFAULT FALSE,
    last_event_version BIGINT NOT NULL DEFAULT 0,
    grant_version BIGINT NOT NULL DEFAULT 0,
    sessions_revoked_before TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_crm_local_users_issuer_subject UNIQUE (issuer, subject)
);

CREATE TABLE crm_grants (
    id UUID PRIMARY KEY,
    local_user_id UUID NOT NULL REFERENCES crm_local_users(id),
    permission VARCHAR(128) NOT NULL,
    branch VARCHAR(64),
    max_amount NUMERIC(19, 2),
    valid_from TIMESTAMP WITH TIME ZONE NOT NULL,
    valid_until TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    approved_by VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_crm_grants_user_id ON crm_grants (local_user_id);

CREATE TABLE crm_grant_requests (
    id UUID PRIMARY KEY,
    local_user_id UUID NOT NULL REFERENCES crm_local_users(id),
    permission VARCHAR(128) NOT NULL,
    branch VARCHAR(64),
    max_amount NUMERIC(19, 2),
    requested_valid_until TIMESTAMP WITH TIME ZONE NOT NULL,
    reason TEXT,
    status VARCHAR(32) NOT NULL,
    decided_by VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_crm_grant_requests_user_id ON crm_grant_requests (local_user_id);

CREATE TABLE crm_customers (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL,
    branch VARCHAR(64) NOT NULL,
    deal_amount NUMERIC(19, 2) NOT NULL,
    status VARCHAR(32) NOT NULL,
    approved_by VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE crm_processed_events (
    event_id VARCHAR(128) PRIMARY KEY,
    issuer VARCHAR(512),
    subject VARCHAR(255),
    event_version BIGINT NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE crm_revoked_sessions (
    sid VARCHAR(255) PRIMARY KEY,
    issuer VARCHAR(512) NOT NULL,
    subject VARCHAR(255),
    revoked_at TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Seed 3 sample customers for ABAC branch & maxAmount verification
INSERT INTO crm_customers (id, code, name, branch, deal_amount, status, approved_by, created_at, updated_at) VALUES
('10000000-0000-0000-0000-000000000001', 'CUST-B01-20M', 'Acme Branch B01 Small Deal', 'B01', 20000000.00, 'PENDING', NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('10000000-0000-0000-0000-000000000002', 'CUST-B01-60M', 'Acme Branch B01 Large Deal', 'B01', 60000000.00, 'PENDING', NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
('10000000-0000-0000-0000-000000000003', 'CUST-B02-10M', 'Beta Branch B02 Standard Deal', 'B02', 10000000.00, 'PENDING', NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP);
