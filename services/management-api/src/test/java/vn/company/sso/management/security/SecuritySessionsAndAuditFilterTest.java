package vn.company.sso.management.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.company.sso.management.app.ApplicationEntity;
import vn.company.sso.management.app.ApplicationRepository;
import vn.company.sso.management.audit.AuditAndOutboxController;
import vn.company.sso.management.audit.AuditLogEntity;
import vn.company.sso.management.audit.AuditLogRepository;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.governance.ApprovalRequestRepository;
import vn.company.sso.management.keycloak.KeycloakAdminGateway;
import vn.company.sso.management.keycloak.KeycloakProperties;
import vn.company.sso.management.outbox.EventDeliveryEntity;
import vn.company.sso.management.outbox.EventDeliveryRepository;
import vn.company.sso.management.outbox.OutboxEventEntity;
import vn.company.sso.management.outbox.OutboxEventRepository;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.tenant.TenantRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecuritySessionsAndAuditFilterTest {

    private static final String PLATFORM_ISS = "https://sso.qtsgroup.vn/realms/platform";

    private Authentication jwtWithSid(String subject, String sid) {
        Jwt.Builder builder = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .issuer(PLATFORM_ISS)
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(10))
                .expiresAt(Instant.now().plusSeconds(300));
        if (sid != null) {
            builder.claim("sid", sid);
        }
        return new JwtAuthenticationToken(builder.build());
    }

    @Test
    void securityOverviewMarksCurrentSessionStrictlyBySidAndRevokeOthersPreservesIt() {
        KeycloakAdminGateway kcGateway = mock(KeycloakAdminGateway.class);
        KeycloakProperties kcProps = new KeycloakProperties();
        kcProps.setPublicBaseUrl("https://sso.qtsgroup.vn");
        SessionContextService sessionCtx = mock(SessionContextService.class);
        AuditService auditService = mock(AuditService.class);

        when(sessionCtx.resolveSession(any())).thenReturn(new SessionContextService.SessionContextResponse(
                PLATFORM_ISS, "sa-sub", "superadmin", AdminRole.GLOBAL_ADMIN, null,
                Instant.now(), "urn:qts:loa:2", true, "GLOBAL_ADMIN", false,
                null, null, null, null, List.of(), List.of(), "https://sso.qtsgroup.vn/realms/platform/account"
        ));
        when(sessionCtx.extractCurrentSessionId(any())).thenAnswer(inv -> {
            Authentication auth = inv.getArgument(0);
            if (auth instanceof JwtAuthenticationToken jwtAuth) {
                return jwtAuth.getToken().getClaimAsString("sid");
            }
            return null;
        });

        long now = Instant.now().toEpochMilli();
        when(kcGateway.listUserSessions("platform", "sa-sub")).thenReturn(List.of(
                new KeycloakAdminGateway.KeycloakUserSession("sid-current", "10.0.0.1", now - 5000, now, List.of("admin-portal")),
                new KeycloakAdminGateway.KeycloakUserSession("sid-other-1", "10.0.0.1", now - 9000, now - 1000, List.of("qsystem"))
        ));
        when(kcGateway.listUserCredentials("platform", "sa-sub")).thenReturn(List.of());

        PublicTrustAndSecurityController controller = new PublicTrustAndSecurityController(
                mock(JdbcTemplate.class),
                mock(TenantRepository.class),
                mock(ApplicationRepository.class),
                mock(EventDeliveryRepository.class),
                mock(OutboxEventRepository.class),
                kcGateway,
                kcProps,
                mock(SecretStore.class),
                sessionCtx,
                mock(WebPushSubscriptionRepository.class),
                mock(WebPushDispatchService.class),
                auditService,
                new ObjectMapper(),
                new TrustStatusPresenter(),
                mock(StepUpMfaGuard.class),
                0L
        );

        // 1. With matching sid -> marks ONLY sid-current
        var withSid = controller.securityOverview(jwtWithSid("sa-sub", "sid-current"));
        assertThat(withSid.currentSessionId()).isEqualTo("sid-current");
        assertThat(withSid.sessions()).anyMatch(s -> "sid-current".equals(s.id()) && s.current());
        assertThat(withSid.sessions()).anyMatch(s -> "sid-other-1".equals(s.id()) && !s.current());

        // 2. Without sid -> marks NO session as current (never guesses by IP!)
        var withoutSid = controller.securityOverview(jwtWithSid("sa-sub", null));
        assertThat(withoutSid.currentSessionId()).isNull();
        assertThat(withoutSid.sessions()).noneMatch(PublicTrustAndSecurityController.ActiveSessionView::current);

        // 3. Revoke others deletes sid-other-1 and preserves sid-current
        var revokedResp = controller.revokeOtherOwnSessions(jwtWithSid("sa-sub", "sid-current"));
        assertThat(revokedResp.getBody()).containsEntry("revokedCount", 1);
        assertThat(revokedResp.getBody()).containsEntry("preservedSessionId", "sid-current");
        verify(kcGateway).deleteSession("platform", "sid-other-1");
        verify(kcGateway, never()).deleteSession("platform", "sid-current");
    }

    @Test
    void auditLogsFilterByManualVsAutomatedOutcomeAndQueryAndOutboxResolvesAppNames() {
        TenantRepository tenantRepo = mock(TenantRepository.class);
        ApplicationRepository appRepo = mock(ApplicationRepository.class);
        ApprovalRequestRepository approvalRepo = mock(ApprovalRequestRepository.class);
        AuditLogRepository auditRepo = mock(AuditLogRepository.class);
        AuditService auditService = mock(AuditService.class);
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        EventDeliveryRepository deliveryRepo = mock(EventDeliveryRepository.class);
        AdminPrincipalResolver resolver = mock(AdminPrincipalResolver.class);

        AdminPrincipal globalAdmin = new AdminPrincipal(
                PLATFORM_ISS, "sa-sub", "superadmin", AdminRole.GLOBAL_ADMIN, null,
                Instant.now(), "urn:qts:loa:2"
        );
        when(resolver.resolve(any(Authentication.class))).thenReturn(globalAdmin);

        Instant t1 = Instant.parse("2026-12-29T08:00:00Z");
        Instant t2 = Instant.parse("2026-12-29T08:05:00Z");
        AuditLogEntity hrmTick = new AuditLogEntity(
                UUID.randomUUID(), "c-1", "op-1", "system:hrm-reconciler", "hrm-scheduler",
                null, "HRM_RECONCILE_RUN", "HRM_SYNC", "qts", "SUCCESS", "{}", t2
        );
        AuditLogEntity manualDelete = new AuditLogEntity(
                UUID.randomUUID(), "c-2", "op-del-99", PLATFORM_ISS, "sa-sub",
                null, "USER_DELETE", "APPROVAL_REQUEST", "emp-24", "SUBMITTED", "{\"email\":\"an@qts.vn\"}", t1
        );
        when(auditRepo.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(hrmTick, manualDelete));

        PlatformTransactionManager noopTx = new PlatformTransactionManager() {
            @Override public TransactionStatus getTransaction(TransactionDefinition d) { return new SimpleTransactionStatus(); }
            @Override public void commit(TransactionStatus s) {}
            @Override public void rollback(TransactionStatus s) {}
        };

        AuditAndOutboxController controller = new AuditAndOutboxController(
                tenantRepo, appRepo, approvalRepo, auditRepo, auditService,
                outboxRepo, deliveryRepo, resolver, new ObjectMapper(), noopTx
        );

        var manualOnly = controller.listAuditLogs(
                null, null, null, "MANUAL", null, null, null, null, null, 50, 0, mock(Authentication.class)
        );
        assertThat(manualOnly).hasSize(1);
        assertThat(manualOnly.get(0).action()).isEqualTo("USER_DELETE");

        var searchQuery = controller.listAuditLogs(
                null, null, null, "ALL", "SUBMITTED", null, "an@qts.vn", null, null, 50, 0, mock(Authentication.class)
        );
        assertThat(searchQuery).hasSize(1);
        assertThat(searchQuery.get(0).operationId()).isEqualTo("op-del-99");

        // Outbox delivery resolves targetAppName
        UUID appId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        OutboxEventEntity ev = new OutboxEventEntity(
                UUID.randomUUID(), "ev-1", tenantId, "qts", PLATFORM_ISS, "u-1",
                "USER_UPDATED", 1L, "{}", "PUBLISHED", 1, null, t2, t2
        );
        EventDeliveryEntity del = new EventDeliveryEntity(
                UUID.randomUUID(), "ev-1", appId, "ACKED", t2, 1, t2, t2
        );
        ApplicationEntity app = mock(ApplicationEntity.class);
        when(app.getId()).thenReturn(appId);
        when(app.getDisplayName()).thenReturn("QSystem Pilot");
        when(outboxRepo.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(ev));
        when(deliveryRepo.findByEventIdInOrderByCreatedAtAsc(List.of("ev-1"))).thenReturn(List.of(del));
        when(appRepo.findAllById(any())).thenReturn(List.of(app));

        var outbox = controller.listOutbox(null, null, 50, 0, mock(Authentication.class));
        assertThat(outbox).hasSize(1);
        assertThat(outbox.get(0).deliveries().get(0).targetAppName()).isEqualTo("QSystem Pilot");
    }
}
