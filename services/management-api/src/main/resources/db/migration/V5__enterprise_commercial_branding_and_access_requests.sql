-- Enterprise Commercial Guardrails, Branding/Email Discovery, and Guided Access Requests

ALTER TABLE tenants ADD COLUMN seat_limit INTEGER;
ALTER TABLE tenants ADD COLUMN expires_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE tenants ADD COLUMN grace_period_days INTEGER NOT NULL DEFAULT 7;
ALTER TABLE tenants ADD COLUMN allowed_email_domains TEXT;
ALTER TABLE tenants ADD COLUMN logo_url VARCHAR(512);
ALTER TABLE tenants ADD COLUMN primary_color VARCHAR(32);
ALTER TABLE tenants ADD COLUMN custom_smtp_json TEXT;

CREATE TABLE access_requests (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    request_scope VARCHAR(32) NOT NULL,
    requester_identity_id UUID REFERENCES identity_records(id),
    requester_email VARCHAR(255) NOT NULL,
    requester_name VARCHAR(255),
    product_code VARCHAR(64) NOT NULL,
    module_code VARCHAR(64),
    feature_code VARCHAR(128),
    reason TEXT,
    status VARCHAR(32) NOT NULL,
    decided_by_sub VARCHAR(255),
    decision_note TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_access_requests_tenant_status ON access_requests (tenant_id, status, created_at);
CREATE INDEX idx_access_requests_scope_status ON access_requests (request_scope, status, created_at);
