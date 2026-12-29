package vn.company.sso.management.identity;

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
@Table(name = "identity_records")
public class IdentityRecordEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "employee_code", nullable = false, updatable = false, length = 128)
    private String employeeCode;

    @Column(name = "issuer", nullable = false, length = 512)
    private String issuer;

    @Column(name = "subject", nullable = false, updatable = false, length = 255)
    private String subject;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Column(name = "full_name", nullable = false, length = 255)
    private String fullName;

    @Enumerated(EnumType.STRING)
    @Column(name = "identity_source", nullable = false, updatable = false, length = 32)
    private IdentitySource identitySource;

    @Column(name = "source_version", nullable = false)
    private long sourceVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private IdentityStatus status;

    @Column(name = "legal_hold", nullable = false)
    private boolean legalHold;

    @Column(name = "temp_password_pending", nullable = false)
    private boolean tempPasswordPending;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected IdentityRecordEntity() {
    }

    public IdentityRecordEntity(
            UUID id,
            UUID tenantId,
            String employeeCode,
            String issuer,
            String subject,
            String email,
            String fullName,
            IdentitySource identitySource,
            long sourceVersion,
            IdentityStatus status,
            boolean legalHold,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.employeeCode = employeeCode;
        this.issuer = issuer;
        this.subject = subject;
        this.email = email;
        this.fullName = fullName;
        this.identitySource = identitySource;
        this.sourceVersion = sourceVersion;
        this.status = status;
        this.legalHold = legalHold;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getEmployeeCode() {
        return employeeCode;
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

    public void setEmail(String email) {
        this.email = email;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public IdentitySource getIdentitySource() {
        return identitySource;
    }

    public long getSourceVersion() {
        return sourceVersion;
    }

    public void setSourceVersion(long sourceVersion) {
        this.sourceVersion = sourceVersion;
    }

    public IdentityStatus getStatus() {
        return status;
    }

    public void setStatus(IdentityStatus status) {
        this.status = status;
    }

    public boolean isLegalHold() {
        return legalHold;
    }

    public void setLegalHold(boolean legalHold) {
        this.legalHold = legalHold;
    }

    public boolean isTempPasswordPending() {
        return tempPasswordPending;
    }

    public void setTempPasswordPending(boolean tempPasswordPending) {
        this.tempPasswordPending = tempPasswordPending;
    }

    public Long getVersion() {
        return version;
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
