package vn.company.sso.worker.persistence;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.company.sso.worker.probe.ProbeTarget;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Repository
public class WorkerJdbcRepository {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final int MAX_PROBE_ERROR_LENGTH = 500;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public record OutboxEventRow(
            UUID id,
            String eventId,
            UUID tenantId,
            String tenantSlug,
            String issuer,
            String subject,
            String eventType,
            long eventVersion,
            String payloadJson,
            String status,
            int attempts,
            Instant nextRetryAt
    ) {
    }

    public WorkerJdbcRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public List<ProbeTarget> findPendingProbeTargets(int batchSize, int maxAttempts) {
        String sql = """
                SELECT c.id, c.application_id, a.fqdn, c.service_cidrs, c.port, c.health_path, c.probe_attempts
                FROM app_ip_configs c
                JOIN applications a ON a.id = c.application_id
                WHERE c.probe_status = 'PENDING'
                  AND c.probe_attempts < ?
                  AND a.probe_exempt_na = FALSE
                  AND a.status IN ('PENDING_NETWORK', 'REGISTERED', 'PILOT', 'ACTIVE')
                  AND (c.status = 'STAGED' OR a.status = 'PENDING_NETWORK')
                ORDER BY c.updated_at ASC
                LIMIT ?
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> mapProbeTarget(rs), maxAttempts, batchSize);
    }

    public void markProbePassed(UUID configId, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE app_ip_configs
                SET probe_status = 'PASSED',
                    probe_attempts = probe_attempts + 1,
                    probe_last_error = NULL,
                    updated_at = ?
                WHERE id = ?
                  AND probe_status = 'PENDING'
                """,
                Timestamp.from(now),
                configId
        );
    }

    public int recordProbeFailure(
            UUID configId,
            int maxAttempts,
            String errorSummary,
            Instant now
    ) {
        String safeError = truncateError(errorSummary);
        return jdbcTemplate.update(
                """
                UPDATE app_ip_configs
                SET probe_status = CASE WHEN probe_attempts + 1 >= ? THEN 'FAILED' ELSE 'PENDING' END,
                    probe_attempts = probe_attempts + 1,
                    probe_last_error = ?,
                    updated_at = ?
                WHERE id = ?
                  AND probe_status = 'PENDING'
                """,
                maxAttempts,
                safeError,
                Timestamp.from(now),
                configId
        );
    }

    /**
     * Claims a batch of due PENDING outbox events using PostgreSQL row locking
     * (FOR UPDATE SKIP LOCKED) and marks them PUBLISHING so network I/O runs
     * outside the DB transaction without concurrent workers double-publishing.
     * Also recovers stale PUBLISHING rows whose updated_at <= staleBefore.
     * Caller MUST invoke within an active transaction.
     */
    public List<OutboxEventRow> claimPendingOutboxEvents(int batchSize, Instant now, Instant staleBefore) {
        jdbcTemplate.update(
                """
                UPDATE outbox_events
                SET status = 'PENDING',
                    next_retry_at = NULL,
                    updated_at = ?
                WHERE status = 'PUBLISHING'
                  AND updated_at <= ?
                """,
                Timestamp.from(now),
                Timestamp.from(staleBefore)
        );
        List<OutboxEventRow> rows = lockPendingOutboxEvents(batchSize, now);
        Timestamp nowTs = Timestamp.from(now);
        for (OutboxEventRow row : rows) {
            jdbcTemplate.update(
                    """
                    UPDATE outbox_events
                    SET status = 'PUBLISHING',
                        updated_at = ?
                    WHERE id = ?
                      AND status = 'PENDING'
                    """,
                    nowTs,
                    row.id()
            );
        }
        return rows;
    }

    /**
     * Locks a batch of due PENDING outbox events using PostgreSQL row locking
     * (FOR UPDATE SKIP LOCKED) so multiple worker replicas never double-publish.
     * Caller MUST invoke within an active transaction.
     */
    public List<OutboxEventRow> lockPendingOutboxEvents(int batchSize, Instant now) {
        String sql = """
                SELECT id, event_id, tenant_id, tenant_slug, issuer, subject,
                       event_type, event_version, payload_json, status, attempts, next_retry_at
                FROM outbox_events
                WHERE status = 'PENDING'
                  AND (next_retry_at IS NULL OR next_retry_at <= ?)
                ORDER BY created_at ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> mapOutboxRow(rs), Timestamp.from(now), batchSize);
    }

    public void markOutboxPublished(UUID id, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE outbox_events
                SET status = 'PUBLISHED',
                    next_retry_at = NULL,
                    updated_at = ?
                WHERE id = ?
                  AND status = 'PUBLISHING'
                """,
                Timestamp.from(now),
                id
        );
    }

    public void recordOutboxRetry(UUID id, int nextAttempts, Instant nextRetryAt, Instant now) {
        jdbcTemplate.update(
                """
                UPDATE outbox_events
                SET status = 'PENDING',
                    attempts = ?,
                    next_retry_at = ?,
                    updated_at = ?
                WHERE id = ?
                  AND status = 'PUBLISHING'
                """,
                nextAttempts,
                Timestamp.from(nextRetryAt),
                Timestamp.from(now),
                id
        );
    }

    public void markOutboxFailed(UUID id, int nextAttempts, Instant now) {
        int updated = jdbcTemplate.update(
                """
                UPDATE outbox_events
                SET status = 'FAILED',
                    attempts = ?,
                    next_retry_at = NULL,
                    updated_at = ?
                WHERE id = ?
                  AND status = 'PUBLISHING'
                """,
                nextAttempts,
                Timestamp.from(now),
                id
        );
        if (updated > 0) {
            jdbcTemplate.update(
                    """
                    UPDATE event_deliveries
                    SET status = 'FAILED',
                        updated_at = ?
                    WHERE event_id = (SELECT event_id FROM outbox_events WHERE id = ?)
                      AND status = 'PENDING'
                    """,
                    Timestamp.from(now),
                    id
            );
        }
    }

    /**
     * Marks an event delivery row as ACKED idempotently.
     * Duplicate ACKs match 0 rows and do not overwrite acked_at or increment attempts.
     */
    public boolean markDeliveryAcked(String eventId, UUID applicationId, Instant ackedAt, Instant now) {
        int updated = jdbcTemplate.update(
                """
                UPDATE event_deliveries
                SET status = 'ACKED',
                    acked_at = COALESCE(acked_at, ?),
                    attempts = attempts + 1,
                    updated_at = ?
                WHERE event_id = ?
                  AND application_id = ?
                  AND status <> 'ACKED'
                """,
                Timestamp.from(ackedAt),
                Timestamp.from(now),
                eventId,
                applicationId
        );
        return updated > 0;
    }

    private ProbeTarget mapProbeTarget(ResultSet rs) throws SQLException {
        return new ProbeTarget(
                rs.getObject("id", UUID.class),
                rs.getObject("application_id", UUID.class),
                rs.getString("fqdn"),
                parseServiceCidrs(rs.getString("service_cidrs")),
                rs.getInt("port"),
                rs.getString("health_path"),
                rs.getInt("probe_attempts")
        );
    }

    private OutboxEventRow mapOutboxRow(ResultSet rs) throws SQLException {
        Timestamp retryTs = rs.getTimestamp("next_retry_at");
        return new OutboxEventRow(
                rs.getObject("id", UUID.class),
                rs.getString("event_id"),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("tenant_slug"),
                rs.getString("issuer"),
                rs.getString("subject"),
                rs.getString("event_type"),
                rs.getLong("event_version"),
                rs.getString("payload_json"),
                rs.getString("status"),
                rs.getInt("attempts"),
                retryTs != null ? retryTs.toInstant() : null
        );
    }

    private List<String> parseServiceCidrs(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("[")) {
            try {
                List<String> parsed = objectMapper.readValue(trimmed, STRING_LIST_TYPE);
                return parsed != null ? parsed : List.of();
            } catch (Exception ignored) {
                return List.of();
            }
        }
        return Arrays.stream(trimmed.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static String truncateError(String error) {
        if (error == null) {
            return "Unknown probe failure";
        }
        String sanitized = error.replace('\r', ' ').replace('\n', ' ').trim();
        if (sanitized.length() > MAX_PROBE_ERROR_LENGTH) {
            return sanitized.substring(0, MAX_PROBE_ERROR_LENGTH);
        }
        return sanitized;
    }
}
