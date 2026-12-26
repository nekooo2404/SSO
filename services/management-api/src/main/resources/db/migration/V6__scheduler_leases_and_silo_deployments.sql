CREATE TABLE scheduler_leases (
    lease_key      VARCHAR(128) PRIMARY KEY,
    owner_id       VARCHAR(128) NOT NULL,
    acquired_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_scheduler_leases_expires_at ON scheduler_leases (expires_at);

CREATE TABLE silo_deployments (
    id                 UUID PRIMARY KEY,
    tenant_id          UUID NOT NULL UNIQUE REFERENCES tenants(id) ON DELETE CASCADE,
    tenant_slug        VARCHAR(64) NOT NULL UNIQUE,
    product_code       VARCHAR(64) NOT NULL DEFAULT 'qsystem',
    public_domain      VARCHAR(255) NOT NULL,
    api_base_url       VARCHAR(512) NOT NULL,
    oidc_client_id     VARCHAR(128) NOT NULL,
    oidc_app_id        UUID,
    status             VARCHAR(32) NOT NULL DEFAULT 'PLANNED',
    health_status      VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN',
    last_probe_at      TIMESTAMP WITH TIME ZONE,
    last_probe_latency_ms INTEGER,
    last_probe_summary TEXT,
    last_push_at       TIMESTAMP WITH TIME ZONE,
    last_push_status   VARCHAR(32),
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at         TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_silo_deployments_status ON silo_deployments (status);
