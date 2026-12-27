package vn.company.sso.management.security;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "web_push_subscriptions")
public class WebPushSubscriptionEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_issuer", nullable = false, length = 512)
    private String userIssuer;

    @Column(name = "user_subject", nullable = false, length = 255)
    private String userSubject;

    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "endpoint", nullable = false, unique = true, columnDefinition = "TEXT")
    private String endpoint;

    @Column(name = "p256dh", nullable = false, length = 512)
    private String p256dh;

    @Column(name = "auth_secret", nullable = false, length = 255)
    private String authSecret;

    @Column(name = "user_agent", length = 512)
    private String userAgent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_used_at", nullable = false)
    private Instant lastUsedAt;

    protected WebPushSubscriptionEntity() {
    }

    public WebPushSubscriptionEntity(
            UUID id,
            String userIssuer,
            String userSubject,
            UUID tenantId,
            String endpoint,
            String p256dh,
            String authSecret,
            String userAgent,
            Instant createdAt,
            Instant lastUsedAt
    ) {
        this.id = id;
        this.userIssuer = userIssuer;
        this.userSubject = userSubject;
        this.tenantId = tenantId;
        this.endpoint = endpoint;
        this.p256dh = p256dh;
        this.authSecret = authSecret;
        this.userAgent = userAgent;
        this.createdAt = createdAt;
        this.lastUsedAt = lastUsedAt;
    }

    public UUID getId() { return id; }
    public String getUserIssuer() { return userIssuer; }
    public String getUserSubject() { return userSubject; }
    public UUID getTenantId() { return tenantId; }
    public String getEndpoint() { return endpoint; }
    public String getP256dh() { return p256dh; }
    public String getAuthSecret() { return authSecret; }
    public String getUserAgent() { return userAgent; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }

    public void setUserIssuer(String userIssuer) { this.userIssuer = userIssuer; }
    public void setUserSubject(String userSubject) { this.userSubject = userSubject; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public void setP256dh(String p256dh) { this.p256dh = p256dh; }
    public void setAuthSecret(String authSecret) { this.authSecret = authSecret; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }
    public void setLastUsedAt(Instant lastUsedAt) { this.lastUsedAt = lastUsedAt; }
}
