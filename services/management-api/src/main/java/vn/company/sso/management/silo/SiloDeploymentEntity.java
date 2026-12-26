package vn.company.sso.management.silo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "silo_deployments")
public class SiloDeploymentEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, unique = true)
    private UUID tenantId;

    @Column(name = "tenant_slug", nullable = false, unique = true, length = 64)
    private String tenantSlug;

    @Column(name = "product_code", nullable = false, length = 64)
    private String productCode;

    @Column(name = "public_domain", nullable = false, length = 255)
    private String publicDomain;

    @Column(name = "api_base_url", nullable = false, length = 512)
    private String apiBaseUrl;

    @Column(name = "oidc_client_id", nullable = false, length = 128)
    private String oidcClientId;

    @Column(name = "oidc_app_id")
    private UUID oidcAppId;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "health_status", nullable = false, length = 32)
    private String healthStatus;

    @Column(name = "last_probe_at")
    private Instant lastProbeAt;

    @Column(name = "last_probe_latency_ms")
    private Integer lastProbeLatencyMs;

    @Column(name = "last_probe_summary", columnDefinition = "TEXT")
    private String lastProbeSummary;

    @Column(name = "last_push_at")
    private Instant lastPushAt;

    @Column(name = "last_push_status", length = 32)
    private String lastPushStatus;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SiloDeploymentEntity() {
    }

    public SiloDeploymentEntity(
            UUID id,
            UUID tenantId,
            String tenantSlug,
            String productCode,
            String publicDomain,
            String apiBaseUrl,
            String oidcClientId,
            UUID oidcAppId,
            String status,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.tenantSlug = tenantSlug;
        this.productCode = productCode;
        this.publicDomain = publicDomain;
        this.apiBaseUrl = apiBaseUrl;
        this.oidcClientId = oidcClientId;
        this.oidcAppId = oidcAppId;
        this.status = status;
        this.healthStatus = "UNKNOWN";
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getTenantSlug() {
        return tenantSlug;
    }

    public void setTenantSlug(String tenantSlug) {
        this.tenantSlug = tenantSlug;
    }

    public String getProductCode() {
        return productCode;
    }

    public void setProductCode(String productCode) {
        this.productCode = productCode;
    }

    public String getPublicDomain() {
        return publicDomain;
    }

    public void setPublicDomain(String publicDomain) {
        this.publicDomain = publicDomain;
    }

    public String getApiBaseUrl() {
        return apiBaseUrl;
    }

    public void setApiBaseUrl(String apiBaseUrl) {
        this.apiBaseUrl = apiBaseUrl;
    }

    public String getOidcClientId() {
        return oidcClientId;
    }

    public void setOidcClientId(String oidcClientId) {
        this.oidcClientId = oidcClientId;
    }

    public UUID getOidcAppId() {
        return oidcAppId;
    }

    public void setOidcAppId(UUID oidcAppId) {
        this.oidcAppId = oidcAppId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getHealthStatus() {
        return healthStatus;
    }

    public void setHealthStatus(String healthStatus) {
        this.healthStatus = healthStatus;
    }

    public Instant getLastProbeAt() {
        return lastProbeAt;
    }

    public void setLastProbeAt(Instant lastProbeAt) {
        this.lastProbeAt = lastProbeAt;
    }

    public Integer getLastProbeLatencyMs() {
        return lastProbeLatencyMs;
    }

    public void setLastProbeLatencyMs(Integer lastProbeLatencyMs) {
        this.lastProbeLatencyMs = lastProbeLatencyMs;
    }

    public String getLastProbeSummary() {
        return lastProbeSummary;
    }

    public void setLastProbeSummary(String lastProbeSummary) {
        this.lastProbeSummary = lastProbeSummary;
    }

    public Instant getLastPushAt() {
        return lastPushAt;
    }

    public void setLastPushAt(Instant lastPushAt) {
        this.lastPushAt = lastPushAt;
    }

    public String getLastPushStatus() {
        return lastPushStatus;
    }

    public void setLastPushStatus(String lastPushStatus) {
        this.lastPushStatus = lastPushStatus;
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
