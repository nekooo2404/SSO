package vn.company.sso.management.security;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "admin_bindings")
public class AdminBindingEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "issuer", nullable = false, length = 512)
    private String issuer;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 32)
    private AdminRole role;

    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "is_company_owner", nullable = false)
    private boolean companyOwner;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AdminBindingEntity() {
    }

    public AdminBindingEntity(
            UUID id,
            String issuer,
            String subject,
            String email,
            AdminRole role,
            UUID tenantId,
            boolean active,
            Instant createdAt
    ) {
        this.id = id;
        this.issuer = issuer;
        this.subject = subject;
        this.email = email;
        this.role = role;
        this.tenantId = tenantId;
        this.active = active;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getSubject() {
        return subject;
    }

    public String getEmail() {
        return email;
    }

    public AdminRole getRole() {
        return role;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isCompanyOwner() {
        return companyOwner;
    }

    public void setCompanyOwner(boolean companyOwner) {
        this.companyOwner = companyOwner;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
