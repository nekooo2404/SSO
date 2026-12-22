package vn.company.sso.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.PlatformTransactionManager;
import vn.company.sso.worker.config.RabbitTopologyConfig;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.outbox.DeliveryAckConsumer;
import vn.company.sso.worker.outbox.DeliveryAckMessage;
import vn.company.sso.worker.outbox.OutboxRelayScheduler;
import vn.company.sso.worker.persistence.WorkerJdbcRepository;
import vn.company.sso.worker.probe.AntiSsrfIpProbeService;
import vn.company.sso.worker.probe.IpProbeScheduler;
import vn.company.sso.worker.probe.ProbeResult;
import vn.company.sso.worker.probe.ProbeTarget;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxRelayAndIsolationTest {

    private JdbcTemplate jdbcTemplate;
    private PlatformTransactionManager transactionManager;
    private WorkerProperties properties;
    private WorkerJdbcRepository repository;
    private RabbitTemplate rabbitTemplate;
    private OutboxRelayScheduler outboxRelayScheduler;
    private DeliveryAckConsumer deliveryAckConsumer;

    @BeforeEach
    void setUp() throws Exception {
        String dbName = "worker_test_" + UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + dbName + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        jdbcTemplate = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);

        // Execute the real management-api V1 Flyway migration SQL against H2 PostgreSQL mode
        Path schemaPath = resolveRepoRoot()
                .resolve("services/management-api/src/main/resources/db/migration/V1__init_management_schema.sql");
        try (var conn = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(schemaPath));
        }

        properties = new WorkerProperties();
        properties.getOutbox().setBatchSize(10);
        properties.getOutbox().setMaxAttempts(3);
        properties.getOutbox().setBaseBackoffSeconds(15);
        properties.getProbe().setMaxAttempts(3);

        repository = new WorkerJdbcRepository(jdbcTemplate, new ObjectMapper());
        rabbitTemplate = mock(RabbitTemplate.class);
        outboxRelayScheduler = new OutboxRelayScheduler(repository, rabbitTemplate, properties, transactionManager);
        deliveryAckConsumer = new DeliveryAckConsumer(repository);
    }

    @Test
    void outboxRelayPublishesPendingEventWithTenantEventRoutingKeyAndMarksPublished() {
        UUID outboxId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        Instant now = Instant.now();

        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (
                    id, event_id, tenant_id, tenant_slug, issuer, subject,
                    event_type, event_version, payload_json, status, attempts, next_retry_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                outboxId,
                "evt-1001",
                tenantId,
                "acme",
                "https://login.sso.local/realms/acme",
                "user-sub-1",
                "USER_REVOKED",
                2L,
                "{\"reason\":\"offboarded\"}",
                "PENDING",
                0,
                Timestamp.from(now.minusSeconds(5)),
                Timestamp.from(now.minusSeconds(5)),
                Timestamp.from(now.minusSeconds(5))
        );

        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(
                eq("sso.lifecycle.exchange"), eq("acme.USER_REVOKED"), any(Message.class), any(CorrelationData.class)
        );

        int published = outboxRelayScheduler.relayPendingBatch();
        assertThat(published).isEqualTo(1);

        ArgumentCaptor<Message> msgCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate, times(1))
                .send(eq("sso.lifecycle.exchange"), eq("acme.USER_REVOKED"), msgCaptor.capture(), any(CorrelationData.class));

        Message sent = msgCaptor.getValue();
        assertThat(new String(sent.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"reason\":\"offboarded\"}");
        assertThat(sent.getMessageProperties().getMessageId()).isEqualTo("evt-1001");
        assertThat(sent.getMessageProperties().getHeader("tenantSlug").toString()).isEqualTo("acme");
        assertThat(sent.getMessageProperties().getHeader("eventType").toString()).isEqualTo("USER_REVOKED");

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_events WHERE id = ?", String.class, outboxId
        );
        assertThat(status).isEqualTo("PUBLISHED");
    }

    @Test
    void outboxRelayRetriesWithBackoffOnBrokerNackTimeoutOrAmqpFailureAndMarksFailedAtMaxAttempts() {
        UUID outboxId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        Instant now = Instant.now();

        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (
                    id, event_id, tenant_id, tenant_slug, issuer, subject,
                    event_type, event_version, payload_json, status, attempts, next_retry_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                outboxId,
                "evt-2002",
                tenantId,
                "globex",
                "https://login.sso.local/realms/globex",
                "user-sub-2",
                "USER_SUSPENDED",
                1L,
                "{\"reason\":\"leave\"}",
                "PENDING",
                0,
                Timestamp.from(now.minusSeconds(10)),
                Timestamp.from(now.minusSeconds(10)),
                Timestamp.from(now.minusSeconds(10))
        );

        doThrow(new AmqpConnectException(new RuntimeException("broker down")))
                .when(rabbitTemplate).send(eq("sso.lifecycle.exchange"), eq("globex.USER_SUSPENDED"), any(Message.class), any(CorrelationData.class));

        // Attempt 1 -> stays PENDING with attempts=1 and future next_retry_at
        outboxRelayScheduler.relayPendingBatch();
        Map<String, Object> row1 = jdbcTemplate.queryForMap(
                "SELECT status, attempts, next_retry_at FROM outbox_events WHERE id = ?", outboxId
        );
        assertThat(row1.get("status")).isEqualTo("PENDING");
        assertThat(((Number) row1.get("attempts")).intValue()).isEqualTo(1);
        assertThat(row1.get("next_retry_at")).isNotNull();

        // Immediate poll should skip while next_retry_at is in the future
        outboxRelayScheduler.relayPendingBatch();
        verify(rabbitTemplate, times(1))
                .send(eq("sso.lifecycle.exchange"), eq("globex.USER_SUSPENDED"), any(Message.class), any(CorrelationData.class));

        // Simulate broker NACK on attempt 2 -> NOT PUBLISHED, reset to PENDING, attempts=2
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(false, "broker nack"));
            return null;
        }).when(rabbitTemplate).send(
                eq("sso.lifecycle.exchange"), eq("globex.USER_SUSPENDED"), any(Message.class), any(CorrelationData.class)
        );
        jdbcTemplate.update("UPDATE outbox_events SET next_retry_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), outboxId);
        assertThat(outboxRelayScheduler.relayPendingBatch()).isZero();
        Map<String, Object> row2 = jdbcTemplate.queryForMap(
                "SELECT status, attempts FROM outbox_events WHERE id = ?", outboxId
        );
        assertThat(row2.get("status")).isEqualTo("PENDING");
        assertThat(((Number) row2.get("attempts")).intValue()).isEqualTo(2);

        // Simulate broker confirm timeout on attempt 3 (maxAttempts = 3) -> FAILED
        OutboxRelayScheduler shortTimeoutScheduler =
                new OutboxRelayScheduler(repository, rabbitTemplate, properties, transactionManager, 50L);
        doAnswer(inv -> null).when(rabbitTemplate).send(
                eq("sso.lifecycle.exchange"), eq("globex.USER_SUSPENDED"), any(Message.class), any(CorrelationData.class)
        );
        jdbcTemplate.update("UPDATE outbox_events SET next_retry_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), outboxId);
        assertThat(shortTimeoutScheduler.relayPendingBatch()).isZero();
        Map<String, Object> row3 = jdbcTemplate.queryForMap(
                "SELECT status, attempts, next_retry_at FROM outbox_events WHERE id = ?", outboxId
        );
        assertThat(row3.get("status")).isEqualTo("FAILED");
        assertThat(((Number) row3.get("attempts")).intValue()).isEqualTo(3);
        assertThat(row3.get("next_retry_at")).isNull();

        // Stale PUBLISHING row older than 60s is recovered and published on broker ACK
        UUID staleId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (
                    id, event_id, tenant_id, tenant_slug, issuer, subject,
                    event_type, event_version, payload_json, status, attempts, next_retry_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                staleId, "evt-stale-pub", tenantId, "acme", "https://login.sso.local/realms/acme",
                "user-sub-3", "USER_UPDATED", 2L, "{}", "PUBLISHING", 0, null,
                Timestamp.from(now.minusSeconds(120)), Timestamp.from(now.minusSeconds(120))
        );
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(
                eq("sso.lifecycle.exchange"), eq("acme.USER_UPDATED"), any(Message.class), any(CorrelationData.class)
        );
        assertThat(outboxRelayScheduler.relayPendingBatch()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM outbox_events WHERE id = ?", String.class, staleId))
                .isEqualTo("PUBLISHED");
    }

    @Test
    void deliveryAckConsumerUpdatesEventDeliveriesIdempotently() {
        UUID deliveryId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        Instant created = Instant.now().minusSeconds(30);

        jdbcTemplate.update(
                """
                INSERT INTO event_deliveries (
                    id, event_id, application_id, status, acked_at, attempts, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                deliveryId,
                "evt-ack-1",
                appId,
                "PENDING",
                null,
                0,
                Timestamp.from(created),
                Timestamp.from(created)
        );

        Instant firstAckTime = Instant.now().minusSeconds(2);
        deliveryAckConsumer.handleAck(new DeliveryAckMessage("evt-ack-1", appId, firstAckTime, "demo-erp"));

        Map<String, Object> afterFirst = jdbcTemplate.queryForMap(
                "SELECT status, acked_at, attempts FROM event_deliveries WHERE id = ?", deliveryId
        );
        assertThat(afterFirst.get("status")).isEqualTo("ACKED");
        assertThat(afterFirst.get("acked_at")).isNotNull();
        assertThat(((Number) afterFirst.get("attempts")).intValue()).isEqualTo(1);
        Object originalAckedAt = afterFirst.get("acked_at");

        // Duplicate ACK must be ignored idempotently without changing acked_at or attempts
        deliveryAckConsumer.handleAck(new DeliveryAckMessage("evt-ack-1", appId, Instant.now().plusSeconds(60), "demo-erp"));

        Map<String, Object> afterDuplicate = jdbcTemplate.queryForMap(
                "SELECT status, acked_at, attempts FROM event_deliveries WHERE id = ?", deliveryId
        );
        assertThat(afterDuplicate.get("status")).isEqualTo("ACKED");
        assertThat(afterDuplicate.get("acked_at")).isEqualTo(originalAckedAt);
        assertThat(((Number) afterDuplicate.get("attempts")).intValue()).isEqualTo(1);

        // Malformed ACK must be rejected without requeue (routed to DLQ via DLX)
        assertThatThrownBy(() -> deliveryAckConsumer.handleAck(new DeliveryAckMessage(" ", appId, Instant.now(), "demo-erp")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> deliveryAckConsumer.handleAck(new DeliveryAckMessage("evt-ack-1", null, Instant.now(), "demo-erp")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    }

    @Test
    void ipProbeSchedulerUpdatesAppIpConfigsProbeStatusAndBoundsAttempts() {
        UUID tenantId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        UUID configId = UUID.randomUUID();
        Instant now = Instant.now();

        jdbcTemplate.update(
                """
                INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, status, legal_hold, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                tenantId, "acme", "Acme Corp", "LOGICAL_REALM", "https://login.sso.local/realms/acme",
                "ACTIVE", false, 0L, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO applications (
                    id, tenant_id, app_code, environment, client_id, display_name, owner_email,
                    fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                appId, tenantId, "erp", "PROD", "acme-erp-prod", "Acme ERP", "owner@acme.local",
                "erp.acme.local", "[\"https://erp.acme.local/callback\"]", false, false,
                "PENDING_NETWORK", 0L, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO app_ip_configs (
                    id, application_id, config_version, status, service_cidrs, port, health_path,
                    shared_vip_approved, probe_status, probe_attempts, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                configId, appId, 1, "STAGED", "[\"10.20.30.0/24\"]", 443, "/healthz",
                false, "PENDING", 0, Timestamp.from(now), Timestamp.from(now)
        );

        AntiSsrfIpProbeService mockProbeService = mock(AntiSsrfIpProbeService.class);
        when(mockProbeService.probe(any(ProbeTarget.class)))
                .thenReturn(ProbeResult.failed("TCP timeout"))
                .thenReturn(ProbeResult.passed("10.20.30.5"));

        IpProbeScheduler scheduler = new IpProbeScheduler(repository, mockProbeService, properties);

        // First run fails -> attempts=1, still PENDING
        assertThat(scheduler.pollAndProbe()).isEqualTo(1);
        Map<String, Object> afterFail = jdbcTemplate.queryForMap(
                "SELECT probe_status, probe_attempts, probe_last_error FROM app_ip_configs WHERE id = ?", configId
        );
        assertThat(afterFail.get("probe_status")).isEqualTo("PENDING");
        assertThat(((Number) afterFail.get("probe_attempts")).intValue()).isEqualTo(1);
        assertThat(afterFail.get("probe_last_error")).isEqualTo("TCP timeout");

        // Second run passes -> probe_status=PASSED, probe_last_error=null
        assertThat(scheduler.pollAndProbe()).isEqualTo(1);
        Map<String, Object> afterPass = jdbcTemplate.queryForMap(
                "SELECT probe_status, probe_attempts, probe_last_error FROM app_ip_configs WHERE id = ?", configId
        );
        assertThat(afterPass.get("probe_status")).isEqualTo("PASSED");
        assertThat(((Number) afterPass.get("probe_attempts")).intValue()).isEqualTo(2);
        assertThat(afterPass.get("probe_last_error")).isNull();
    }

    @Test
    void ipProbeSchedulerMarksFailedAtMaxAttemptsAndSkipsDraftOrExemptApps() {
        UUID tenantId = UUID.randomUUID();
        UUID activeAppId = UUID.randomUUID();
        UUID draftAppId = UUID.randomUUID();
        UUID exemptAppId = UUID.randomUUID();
        UUID failingConfigId = UUID.randomUUID();
        UUID draftConfigId = UUID.randomUUID();
        UUID exemptConfigId = UUID.randomUUID();
        Instant now = Instant.now();

        jdbcTemplate.update(
                """
                INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, status, legal_hold, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                tenantId, "beta", "Beta Corp", "LOGICAL_REALM", "https://login.sso.local/realms/beta",
                "ACTIVE", false, 0L, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO applications (
                    id, tenant_id, app_code, environment, client_id, display_name, owner_email,
                    fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                activeAppId, tenantId, "crm", "PROD", "beta-crm-prod", "Beta CRM", "owner@beta.local",
                "crm.beta.local", "[\"https://crm.beta.local/callback\"]", false, false,
                "ACTIVE", 0L, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO applications (
                    id, tenant_id, app_code, environment, client_id, display_name, owner_email,
                    fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                draftAppId, tenantId, "draftapp", "PROD", "beta-draft-prod", "Draft App", "owner@beta.local",
                "draft.beta.local", "[\"https://draft.beta.local/callback\"]", false, false,
                "DRAFT", 0L, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO applications (
                    id, tenant_id, app_code, environment, client_id, display_name, owner_email,
                    fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                exemptAppId, tenantId, "exemptapp", "PROD", "beta-exempt-prod", "Exempt App", "owner@beta.local",
                "exempt.beta.local", "[\"https://exempt.beta.local/callback\"]", true, false,
                "ACTIVE", 0L, Timestamp.from(now), Timestamp.from(now)
        );

        jdbcTemplate.update(
                """
                INSERT INTO app_ip_configs (
                    id, application_id, config_version, status, service_cidrs, port, health_path,
                    shared_vip_approved, probe_status, probe_attempts, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                failingConfigId, activeAppId, 2, "STAGED", "[\"10.30.40.0/24\"]", 443, "/healthz",
                false, "PENDING", 0, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO app_ip_configs (
                    id, application_id, config_version, status, service_cidrs, port, health_path,
                    shared_vip_approved, probe_status, probe_attempts, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                draftConfigId, draftAppId, 1, "STAGED", "[\"10.30.40.0/24\"]", 443, "/healthz",
                false, "PENDING", 0, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO app_ip_configs (
                    id, application_id, config_version, status, service_cidrs, port, health_path,
                    shared_vip_approved, probe_status, probe_attempts, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                exemptConfigId, exemptAppId, 1, "STAGED", "[\"10.30.40.0/24\"]", 443, "/healthz",
                false, "PENDING", 0, Timestamp.from(now), Timestamp.from(now)
        );

        AntiSsrfIpProbeService mockProbeService = mock(AntiSsrfIpProbeService.class);
        when(mockProbeService.probe(any(ProbeTarget.class)))
                .thenReturn(ProbeResult.failed("Connection refused"));

        IpProbeScheduler scheduler = new IpProbeScheduler(repository, mockProbeService, properties);

        // Only activeAppId's STAGED config is eligible (DRAFT and probe_exempt_na=true are excluded)
        assertThat(scheduler.pollAndProbe()).isEqualTo(1);
        assertThat(scheduler.pollAndProbe()).isEqualTo(1);
        assertThat(scheduler.pollAndProbe()).isEqualTo(1);

        // After 3 failures (maxAttempts=3), status becomes FAILED and subsequent polls skip it
        assertThat(scheduler.pollAndProbe()).isEqualTo(0);

        Map<String, Object> failedRow = jdbcTemplate.queryForMap(
                "SELECT probe_status, probe_attempts, probe_last_error FROM app_ip_configs WHERE id = ?",
                failingConfigId
        );
        assertThat(failedRow.get("probe_status")).isEqualTo("FAILED");
        assertThat(((Number) failedRow.get("probe_attempts")).intValue()).isEqualTo(3);
        assertThat(failedRow.get("probe_last_error")).isEqualTo("Connection refused");
    }

    @Test
    void recordProbeFailureAtomicallyIncrementsAttemptsAndTransitionsToFailedAtMaxAttempts() {
        UUID tenantId = UUID.randomUUID();
        UUID appId = UUID.randomUUID();
        UUID configId = UUID.randomUUID();
        Instant now = Instant.now();

        jdbcTemplate.update(
                """
                INSERT INTO tenants (id, slug, display_name, isolation_mode, issuer_url, status, legal_hold, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                tenantId, "gamma", "Gamma Corp", "LOGICAL_REALM", "https://login.sso.local/realms/gamma",
                "ACTIVE", false, 0L, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO applications (
                    id, tenant_id, app_code, environment, client_id, display_name, owner_email,
                    fqdn, redirect_uris, probe_exempt_na, secret_handed_off, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                appId, tenantId, "hr", "PROD", "gamma-hr-prod", "Gamma HR", "owner@gamma.local",
                "hr.gamma.local", "[\"https://hr.gamma.local/callback\"]", false, false,
                "PENDING_NETWORK", 0L, Timestamp.from(now), Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                INSERT INTO app_ip_configs (
                    id, application_id, config_version, status, service_cidrs, port, health_path,
                    shared_vip_approved, probe_status, probe_attempts, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                configId, appId, 1, "STAGED", "[\"10.40.50.0/24\"]", 443, "/healthz",
                false, "PENDING", 0, Timestamp.from(now), Timestamp.from(now)
        );

        int maxAttempts = 3;

        // Failure 1 -> probe_attempts=1, probe_status=PENDING
        assertThat(repository.recordProbeFailure(configId, maxAttempts, "err-1", now.plusSeconds(1))).isEqualTo(1);
        Map<String, Object> after1 = jdbcTemplate.queryForMap(
                "SELECT probe_status, probe_attempts, probe_last_error FROM app_ip_configs WHERE id = ?", configId
        );
        assertThat(after1.get("probe_status")).isEqualTo("PENDING");
        assertThat(((Number) after1.get("probe_attempts")).intValue()).isEqualTo(1);
        assertThat(after1.get("probe_last_error")).isEqualTo("err-1");

        // Failure 2 -> probe_attempts=2, probe_status=PENDING
        assertThat(repository.recordProbeFailure(configId, maxAttempts, "err-2", now.plusSeconds(2))).isEqualTo(1);
        Map<String, Object> after2 = jdbcTemplate.queryForMap(
                "SELECT probe_status, probe_attempts, probe_last_error FROM app_ip_configs WHERE id = ?", configId
        );
        assertThat(after2.get("probe_status")).isEqualTo("PENDING");
        assertThat(((Number) after2.get("probe_attempts")).intValue()).isEqualTo(2);
        assertThat(after2.get("probe_last_error")).isEqualTo("err-2");

        // Failure 3 (reaches maxAttempts) -> probe_attempts=3, probe_status=FAILED
        assertThat(repository.recordProbeFailure(configId, maxAttempts, "err-3", now.plusSeconds(3))).isEqualTo(1);
        Map<String, Object> after3 = jdbcTemplate.queryForMap(
                "SELECT probe_status, probe_attempts, probe_last_error FROM app_ip_configs WHERE id = ?", configId
        );
        assertThat(after3.get("probe_status")).isEqualTo("FAILED");
        assertThat(((Number) after3.get("probe_attempts")).intValue()).isEqualTo(3);
        assertThat(after3.get("probe_last_error")).isEqualTo("err-3");

        // Failure 4 on already-FAILED row -> 0 rows updated, state preserved
        assertThat(repository.recordProbeFailure(configId, maxAttempts, "err-4", now.plusSeconds(4))).isEqualTo(0);
        Map<String, Object> after4 = jdbcTemplate.queryForMap(
                "SELECT probe_status, probe_attempts, probe_last_error FROM app_ip_configs WHERE id = ?", configId
        );
        assertThat(after4.get("probe_status")).isEqualTo("FAILED");
        assertThat(((Number) after4.get("probe_attempts")).intValue()).isEqualTo(3);
        assertThat(after4.get("probe_last_error")).isEqualTo("err-3");
    }

    @Test
    void schedulingPoolSizeIsConfiguredAtLeastTwoToPreventProbeStarvation() {
        Path appYmlPath = resolveRepoRoot().resolve("services/sso-worker/src/main/resources/application.yml");
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource(appYmlPath));
        Properties loaded = yaml.getObject();

        assertThat(loaded).isNotNull();
        String poolSizeProp = loaded.getProperty("spring.task.scheduling.pool.size");
        assertThat(poolSizeProp)
                .as("spring.task.scheduling.pool.size must be configured in application.yml")
                .isNotBlank();
        assertThat(Integer.parseInt(poolSizeProp.trim()))
                .as("Scheduling pool size must be >= 2 so slow IP probes cannot starve OutboxRelayScheduler")
                .isGreaterThanOrEqualTo(2);
        assertThat(loaded.getProperty("spring.rabbitmq.publisher-confirm-type")).isEqualTo("correlated");
        assertThat(loaded.getProperty("spring.rabbitmq.publisher-returns")).isEqualTo("true");
        assertThat(OutboxRelayScheduler.class.getDeclaredConstructors()).anyMatch(c ->
                c.getParameterCount() == 4
                        && c.isAnnotationPresent(org.springframework.beans.factory.annotation.Autowired.class));
    }

    @Test
    void rabbitTopologyDeclaresLifecycleExchangeDlxAckQueueAndDlqBinding() {
        RabbitTopologyConfig config = new RabbitTopologyConfig();
        TopicExchange lifecycleExchange = config.lifecycleExchange(properties);
        TopicExchange dlx = config.lifecycleDlx(properties);
        Queue ackQueue = config.ackQueue(properties);
        Queue dlq = config.lifecycleDlq(properties);
        Binding dlqBinding = config.lifecycleDlqBinding(dlq, dlx);

        assertThat(lifecycleExchange.getName()).isEqualTo("sso.lifecycle.exchange");
        assertThat(lifecycleExchange.isDurable()).isTrue();
        assertThat(dlx.getName()).isEqualTo("sso.lifecycle.dlx");
        assertThat(dlx.isDurable()).isTrue();
        assertThat(ackQueue.getName()).isEqualTo("sso.ack.queue");
        assertThat(ackQueue.isDurable()).isTrue();
        assertThat(dlq.getName()).isEqualTo("sso.lifecycle.dlq");
        assertThat(dlq.isDurable()).isTrue();
        assertThat(dlqBinding.getExchange()).isEqualTo("sso.lifecycle.dlx");
        assertThat(dlqBinding.getDestination()).isEqualTo("sso.lifecycle.dlq");
        assertThat(dlqBinding.getRoutingKey()).isEqualTo("#");
    }

    @Test
    void isolationGuardEnforcesZeroVaultAndZeroKeycloakReferencesInWorkerModule() throws IOException {
        Path workerDir = resolveRepoRoot().resolve("services/sso-worker");
        Path pomPath = workerDir.resolve("pom.xml");
        Path appYmlPath = workerDir.resolve("src/main/resources/application.yml");

        String pomContent = Files.readString(pomPath, StandardCharsets.UTF_8).toLowerCase();
        String appYmlContent = Files.readString(appYmlPath, StandardCharsets.UTF_8).toLowerCase();

        assertThat(pomContent)
                .as("services/sso-worker/pom.xml MUST NOT reference Vault or Keycloak")
                .doesNotContain("vault")
                .doesNotContain("keycloak");
        assertThat(appYmlContent)
                .as("services/sso-worker/src/main/resources/application.yml MUST NOT reference Vault or Keycloak")
                .doesNotContain("vault")
                .doesNotContain("keycloak");

        Path mainJavaDir = workerDir.resolve("src/main/java");
        assertThat(Files.exists(mainJavaDir)).isTrue();
        try (Stream<Path> javaFiles = Files.walk(mainJavaDir)) {
            List<Path> files = javaFiles.filter(p -> p.toString().endsWith(".java")).toList();
            assertThat(files).isNotEmpty();
            for (Path javaFile : files) {
                String source = Files.readString(javaFile, StandardCharsets.UTF_8).toLowerCase();
                assertThat(source)
                        .as("Worker source %s MUST NOT reference Vault or Keycloak", javaFile.getFileName())
                        .doesNotContain("vault")
                        .doesNotContain("keycloak");
            }
        }
    }

    private static Path resolveRepoRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        if (Files.exists(current.resolve("services/sso-worker/pom.xml"))) {
            return current;
        }
        if (current.endsWith(Path.of("services", "sso-worker"))) {
            return current.getParent().getParent();
        }
        throw new IllegalStateException("Cannot resolve repository root from " + current);
    }
}
