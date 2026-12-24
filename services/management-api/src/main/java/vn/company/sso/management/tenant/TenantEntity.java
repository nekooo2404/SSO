package vn.company.sso.management.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenants")
public class TenantEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "slug", nullable = false, unique = true, length = 64)
    private String slug;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "isolation_mode", nullable = false, updatable = false, length = 32)
    private IsolationMode isolationMode;

    @Column(name = "issuer_url", nullable = false, length = 512)
    private String issuerUrl;

    @Column(name = "keycloak_endpoint", length = 512)
    private String keycloakEndpoint;

    @Column(name = "vault_secret_path", length = 512)
    private String vaultSecretPath;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private TenantStatus status;

    @Column(name = "legal_hold", nullable = false)
    private boolean legalHold;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "tombstone_at")
    private Instant tombstoneAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TenantEntity() {
    }

    public TenantEntity(
            UUID id,
            String slug,
            String displayName,
            IsolationMode isolationMode,
            String issuerUrl,
            String keycloakEndpoint,
            String vaultSecretPath,
            TenantStatus status,
            boolean legalHold,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.slug = slug;
        this.displayName = displayName;
        this.isolationMode = isolationMode;
        this.issuerUrl = issuerUrl;
        this.keycloakEndpoint = keycloakEndpoint;
        this.vaultSecretPath = vaultSecretPath;
        this.status = status;
        this.legalHold = legalHold;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public IsolationMode getIsolationMode() {
        return isolationMode;
    }

    public String getIssuerUrl() {
        return issuerUrl;
    }

    public void setIssuerUrl(String issuerUrl) {
        this.issuerUrl = issuerUrl;
    }

    public String getKeycloakEndpoint() {
        return keycloakEndpoint;
    }

    public void setKeycloakEndpoint(String keycloakEndpoint) {
        this.keycloakEndpoint = keycloakEndpoint;
    }

    public String getVaultSecretPath() {
        return vaultSecretPath;
    }

    public void setVaultSecretPath(String vaultSecretPath) {
        this.vaultSecretPath = vaultSecretPath;
    }

    public TenantStatus getStatus() {
        return status;
    }

    public void setStatus(TenantStatus status) {
        this.status = status;
    }

    public boolean isLegalHold() {
        return legalHold;
    }

    public void setLegalHold(boolean legalHold) {
        this.legalHold = legalHold;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getTombstoneAt() {
        return tombstoneAt;
    }

    public void setTombstoneAt(Instant tombstoneAt) {
        this.tombstoneAt = tombstoneAt;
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
