package vn.company.sso.crm.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "crm_processed_events")
public class CrmProcessedEventEntity {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false, length = 128)
    private String eventId;

    @Column(name = "issuer", length = 512)
    private String issuer;

    @Column(name = "subject", length = 255)
    private String subject;

    @Column(name = "event_version", nullable = false)
    private long eventVersion;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected CrmProcessedEventEntity() {
    }

    public CrmProcessedEventEntity(
            String eventId,
            String issuer,
            String subject,
            long eventVersion,
            Instant processedAt
    ) {
        this.eventId = eventId;
        this.issuer = issuer;
        this.subject = subject;
        this.eventVersion = eventVersion;
        this.processedAt = processedAt;
    }

    public String getEventId() {
        return eventId;
    }

    public String getIssuer() {
        return issuer;
    }

    public String getSubject() {
        return subject;
    }

    public long getEventVersion() {
        return eventVersion;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
