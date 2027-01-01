package vn.company.sso.management.app;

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
@Table(name = "applications")
public class ApplicationEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "app_code", nullable = false, length = 64)
    private String appCode;

    @Column(name = "environment", nullable = false, length = 16)
    private String environment;

    @Column(name = "client_id", nullable = false, unique = true, length = 128)
    private String clientId;

    @Column(name = "display_name", nullable = false, length = 255)
    private String displayName;

    @Column(name = "owner_email", nullable = false, length = 255)
    private String ownerEmail;

    @Column(name = "fqdn", nullable = false, length = 255)
    private String fqdn;

    @Column(name = "redirect_uris", nullable = false, columnDefinition = "TEXT")
    private String redirectUris;

    @Column(name = "logout_uri", length = 512)
    private String logoutUri;

    @Column(name = "backchannel_logout_uri", length = 512)
    private String backchannelLogoutUri;

    @Column(name = "probe_exempt_na", nullable = false)
    private boolean probeExemptNa;

    @Column(name = "secret_handed_off", nullable = false)
    private boolean secretHandedOff;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private AppStatus status;

    @Column(name = "vault_secret_path", length = 512)
    private String vaultSecretPath;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "tombstone_at")
    private Instant tombstoneAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ApplicationEntity() {
    }

    public ApplicationEntity(
            UUID id,
            UUID tenantId,
            String appCode,
            String environment,
            String clientId,
            String displayName,
            String ownerEmail,
            String fqdn,
            String redirectUris,
            String logoutUri,
            String backchannelLogoutUri,
            boolean probeExemptNa,
            boolean secretHandedOff,
            AppStatus status,
            String vaultSecretPath,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.appCode = appCode;
        this.environment = environment;
        this.clientId = clientId;
        this.displayName = displayName;
        this.ownerEmail = ownerEmail;
        this.fqdn = fqdn;
        this.redirectUris = redirectUris;
        this.logoutUri = logoutUri;
        this.backchannelLogoutUri = backchannelLogoutUri;
        this.probeExemptNa = probeExemptNa;
        this.secretHandedOff = secretHandedOff;
        this.status = status;
        this.vaultSecretPath = vaultSecretPath;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getAppCode() {
        return appCode;
    }

    public String getEnvironment() {
        return environment;
    }

    public String getClientId() {
        return clientId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getOwnerEmail() {
        return ownerEmail;
    }

    public String getFqdn() {
        return fqdn;
    }

    public String getRedirectUris() {
        return redirectUris;
    }

    public String getLogoutUri() {
        return logoutUri;
    }

    public String getBackchannelLogoutUri() {
        return backchannelLogoutUri;
    }

    public boolean isProbeExemptNa() {
        return probeExemptNa;
    }

    public void setProbeExemptNa(boolean probeExemptNa) {
        this.probeExemptNa = probeExemptNa;
    }

    public boolean isSecretHandedOff() {
        return secretHandedOff;
    }

    public void setSecretHandedOff(boolean secretHandedOff) {
        this.secretHandedOff = secretHandedOff;
    }

    public AppStatus getStatus() {
        return status;
    }

    public void setStatus(AppStatus status) {
        this.status = status;
    }

    public String getVaultSecretPath() {
        return vaultSecretPath;
    }

    public void setVaultSecretPath(String vaultSecretPath) {
        this.vaultSecretPath = vaultSecretPath;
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
