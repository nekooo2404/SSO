package vn.company.sso.crm.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "crm_local_users")
public class CrmLocalUserEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "issuer", nullable = false, length = 512)
    private String issuer;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    @Column(name = "tenant_slug", nullable = false, length = 64)
    private String tenantSlug;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "full_name", length = 255)
    private String fullName;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "tenant_active", nullable = false)
    private boolean tenantActive;

    @Column(name = "app_detached", nullable = false)
    private boolean appDetached;

    @Column(name = "is_crm_admin", nullable = false)
    private boolean crmAdmin;

    @Column(name = "last_event_version", nullable = false)
    private long lastEventVersion;

    @Column(name = "grant_version", nullable = false)
    private long grantVersion;

    @Column(name = "sessions_revoked_before")
    private Instant sessionsRevokedBefore;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CrmLocalUserEntity() {
    }

    public CrmLocalUserEntity(
            UUID id,
            String issuer,
            String subject,
            String tenantSlug,
            String email,
            String fullName,
            boolean active,
            boolean tenantActive,
            boolean crmAdmin,
            long lastEventVersion,
            long grantVersion,
            Instant sessionsRevokedBefore,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.issuer = issuer;
        this.subject = subject;
        this.tenantSlug = tenantSlug;
        this.email = email;
        this.fullName = fullName;
        this.active = active;
        this.tenantActive = tenantActive;
        this.appDetached = false;
        this.crmAdmin = crmAdmin;
        this.lastEventVersion = lastEventVersion;
        this.grantVersion = grantVersion;
        this.sessionsRevokedBefore = sessionsRevokedBefore;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getIssuer() {
        return issuer;
    }

    public String getSubject() {
        return subject;
    }

    public String getTenantSlug() {
        return tenantSlug;
    }

    public void setTenantSlug(String tenantSlug) {
        this.tenantSlug = tenantSlug;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isTenantActive() {
        return tenantActive;
    }

    public void setTenantActive(boolean tenantActive) {
        this.tenantActive = tenantActive;
    }

    public boolean isAppDetached() {
        return appDetached;
    }

    public void setAppDetached(boolean appDetached) {
        this.appDetached = appDetached;
    }

    public boolean isCrmAdmin() {
        return crmAdmin;
    }

    public void setCrmAdmin(boolean crmAdmin) {
        this.crmAdmin = crmAdmin;
    }

    public long getLastEventVersion() {
        return lastEventVersion;
    }

    public void setLastEventVersion(long lastEventVersion) {
        this.lastEventVersion = lastEventVersion;
    }

    public long getGrantVersion() {
        return grantVersion;
    }

    public void setGrantVersion(long grantVersion) {
        this.grantVersion = grantVersion;
    }

    public void incrementGrantVersion() {
        this.grantVersion++;
    }

    public Instant getSessionsRevokedBefore() {
        return sessionsRevokedBefore;
    }

    public void setSessionsRevokedBefore(Instant sessionsRevokedBefore) {
        this.sessionsRevokedBefore = sessionsRevokedBefore;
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
