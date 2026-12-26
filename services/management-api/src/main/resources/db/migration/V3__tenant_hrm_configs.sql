-- Multi-tenant authoritative HRM configuration (supports N dedicated/silo QSystem instances)

CREATE TABLE tenant_hrm_configs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL UNIQUE REFERENCES tenants(id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL DEFAULT 'QSYSTEM',
    base_url VARCHAR(512) NOT NULL,
    external_tenant_slug VARCHAR(64),
    hmac_secret_path VARCHAR(512) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    reconcile_interval_seconds INT NOT NULL DEFAULT 300,
    last_sync_at TIMESTAMP WITH TIME ZONE,
    last_sync_trigger VARCHAR(32),
    last_sync_outcome VARCHAR(32) NOT NULL DEFAULT 'NEVER',
    last_sync_stats_json TEXT,
    last_error TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_tenant_hrm_configs_enabled ON tenant_hrm_configs (enabled);
