package vn.company.sso.management.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenant_hrm_configs")
public class TenantHrmConfigEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, unique = true, updatable = false)
    private UUID tenantId;

    @Column(name = "provider", nullable = false, length = 32)
    private String provider;

    @Column(name = "base_url", nullable = false, length = 512)
    private String baseUrl;

    @Column(name = "external_tenant_slug", length = 64)
    private String externalTenantSlug;

    @Column(name = "hmac_secret_path", nullable = false, length = 512)
    private String hmacSecretPath;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "reconcile_interval_seconds", nullable = false)
    private int reconcileIntervalSeconds;

    @Column(name = "last_sync_at")
    private Instant lastSyncAt;

    @Column(name = "last_sync_trigger", length = 32)
    private String lastSyncTrigger;

    @Column(name = "last_sync_outcome", nullable = false, length = 32)
    private String lastSyncOutcome;

    @Column(name = "last_sync_stats_json", columnDefinition = "TEXT")
    private String lastSyncStatsJson;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TenantHrmConfigEntity() {
    }

    public TenantHrmConfigEntity(
            UUID id,
            UUID tenantId,
            String provider,
            String baseUrl,
            String externalTenantSlug,
            String hmacSecretPath,
            boolean enabled,
            int reconcileIntervalSeconds,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.provider = provider;
        this.baseUrl = baseUrl;
        this.externalTenantSlug = externalTenantSlug;
        this.hmacSecretPath = hmacSecretPath;
        this.enabled = enabled;
        this.reconcileIntervalSeconds = reconcileIntervalSeconds;
        this.lastSyncOutcome = "NEVER";
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getExternalTenantSlug() {
        return externalTenantSlug;
    }

    public void setExternalTenantSlug(String externalTenantSlug) {
        this.externalTenantSlug = externalTenantSlug;
    }

    public String getHmacSecretPath() {
        return hmacSecretPath;
    }

    public void setHmacSecretPath(String hmacSecretPath) {
        this.hmacSecretPath = hmacSecretPath;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getReconcileIntervalSeconds() {
        return reconcileIntervalSeconds;
    }

    public void setReconcileIntervalSeconds(int reconcileIntervalSeconds) {
        this.reconcileIntervalSeconds = reconcileIntervalSeconds;
    }

    public Instant getLastSyncAt() {
        return lastSyncAt;
    }

    public void setLastSyncAt(Instant lastSyncAt) {
        this.lastSyncAt = lastSyncAt;
    }

    public String getLastSyncTrigger() {
        return lastSyncTrigger;
    }

    public void setLastSyncTrigger(String lastSyncTrigger) {
        this.lastSyncTrigger = lastSyncTrigger;
    }

    public String getLastSyncOutcome() {
        return lastSyncOutcome;
    }

    public void setLastSyncOutcome(String lastSyncOutcome) {
        this.lastSyncOutcome = lastSyncOutcome;
    }

    public String getLastSyncStatsJson() {
        return lastSyncStatsJson;
    }

    public void setLastSyncStatsJson(String lastSyncStatsJson) {
        this.lastSyncStatsJson = lastSyncStatsJson;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
