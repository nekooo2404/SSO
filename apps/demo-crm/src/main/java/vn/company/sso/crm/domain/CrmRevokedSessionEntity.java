package vn.company.sso.crm.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "crm_revoked_sessions")
public class CrmRevokedSessionEntity {

    @Id
    @Column(name = "sid", nullable = false, updatable = false, length = 255)
    private String sid;

    @Column(name = "issuer", nullable = false, length = 512)
    private String issuer;

    @Column(name = "subject", length = 255)
    private String subject;

    @Column(name = "revoked_at", nullable = false)
    private Instant revokedAt;

    protected CrmRevokedSessionEntity() {
    }

    public CrmRevokedSessionEntity(String sid, String issuer, String subject, Instant revokedAt) {
        this.sid = sid;
        this.issuer = issuer;
        this.subject = subject;
        this.revokedAt = revokedAt;
    }

    public String getSid() {
        return sid;
    }

    public String getIssuer() {
        return issuer;
    }

    public String getSubject() {
        return subject;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }
}
