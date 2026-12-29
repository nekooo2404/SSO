package vn.company.sso.management.governance;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import vn.company.sso.management.audit.AuditRecordCmd;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.config.GovernanceProperties;
import vn.company.sso.management.exception.ConflictException;
import vn.company.sso.management.exception.ForbiddenException;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.identity.IdentitySource;
import vn.company.sso.management.identity.IdentityStatus;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminPrincipalResolver;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.security.StepUpMfaGuard;
import vn.company.sso.management.security.StepUpOperation;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;
import vn.company.sso.management.tenant.TenantStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApprovalWithdrawAndEnrichmentTest {

    private static final Instant NOW = Instant.parse("2026-12-29T09:00:00Z");
    private static final String PLATFORM_ISS = "https://sso.qtsgroup.vn/realms/platform";
    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private PlatformTransactionManager noopTxManager() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
    }

    private ApprovalRequestEntity pendingUserDeleteRequest(UUID id, String requesterSub, long version) {
        ApprovalRequestEntity entity = new ApprovalRequestEntity(
                id,
                "op-del-001",
                ActionType.USER_DELETE,
                TENANT_ID,
                "22222222-2222-2222-2222-222222222222",
                "{\"email\":\"an.nm@qtsgroup.vn\",\"employeeCode\":\"NV-024\",\"fullName\":\"Nguyễn Minh An\"}",
                ApprovalStatus.PENDING,
                PLATFORM_ISS,
                requesterSub,
                NOW.plusSeconds(3600),
                NOW.minusSeconds(60),
                NOW.minusSeconds(60)
        );
        try {
            var field = ApprovalRequestEntity.class.getDeclaredField("version");
            field.setAccessible(true);
            field.set(entity, version);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return entity;
    }

    @Test
    void requesterCanWithdrawOwnPendingRequestWithoutStepUpMfa() {
        ApprovalRequestRepository repo = mock(ApprovalRequestRepository.class);
        AdminPrincipalResolver resolver = mock(AdminPrincipalResolver.class);
        StepUpMfaGuard stepUpGuard = mock(StepUpMfaGuard.class);
        AuditService auditService = mock(AuditService.class);
        GovernanceProperties props = new GovernanceProperties();

        UUID reqId = UUID.randomUUID();
        ApprovalRequestEntity pending = pendingUserDeleteRequest(reqId, "superadmin-sub", 3L);
        when(repo.findById(reqId)).thenReturn(Optional.of(pending));
        when(repo.saveAndFlush(any(ApprovalRequestEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        ApprovalService service = new ApprovalService(
                repo, resolver, stepUpGuard, auditService, props, List.of(), noopTxManager(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        // Stale auth_time and LoA 1 — withdraw MUST NOT require Step-up MFA
        AdminPrincipal requester = new AdminPrincipal(
                PLATFORM_ISS, "superadmin-sub", "superadmin@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, NOW.minusSeconds(7200), "urn:qts:loa:1"
        );

        ApprovalRequestEntity withdrawn = service.withdraw(reqId, requester, 3L, "Gửi nhầm tài khoản");

        assertThat(withdrawn.getStatus()).isEqualTo(ApprovalStatus.WITHDRAWN);
        assertThat(withdrawn.getDecisionReason()).isEqualTo("Gửi nhầm tài khoản");
        verify(stepUpGuard, never()).requireStepUp(any(), any(StepUpOperation.class));

        ArgumentCaptor<AuditRecordCmd> auditCaptor = ArgumentCaptor.forClass(AuditRecordCmd.class);
        verify(auditService).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().outcome()).isEqualTo("WITHDRAWN");
        assertThat(auditCaptor.getValue().actorSub()).isEqualTo("superadmin-sub");
    }

    @Test
    void nonRequesterCannotWithdrawAndEmitsDeniedAudit() {
        ApprovalRequestRepository repo = mock(ApprovalRequestRepository.class);
        AdminPrincipalResolver resolver = mock(AdminPrincipalResolver.class);
        StepUpMfaGuard stepUpGuard = mock(StepUpMfaGuard.class);
        AuditService auditService = mock(AuditService.class);
        GovernanceProperties props = new GovernanceProperties();

        UUID reqId = UUID.randomUUID();
        ApprovalRequestEntity pending = pendingUserDeleteRequest(reqId, "maker-sub", 1L);
        when(repo.findById(reqId)).thenReturn(Optional.of(pending));

        ApprovalService service = new ApprovalService(
                repo, resolver, stepUpGuard, auditService, props, List.of(), noopTxManager(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        AdminPrincipal otherAdmin = new AdminPrincipal(
                PLATFORM_ISS, "other-admin-sub", "other@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, NOW.minusSeconds(30), "urn:qts:loa:2"
        );

        assertThatThrownBy(() -> service.withdraw(reqId, otherAdmin, 1L, "cancel"))
                .isInstanceOf(ForbiddenException.class);

        ArgumentCaptor<AuditRecordCmd> auditCaptor = ArgumentCaptor.forClass(AuditRecordCmd.class);
        verify(auditService).record(auditCaptor.capture());
        assertThat(auditCaptor.getValue().outcome()).isEqualTo("DENIED");
        assertThat(auditCaptor.getValue().action()).isEqualTo("APPROVAL_WITHDRAW");
    }

    @Test
    void withdrawingNonPendingRequestThrowsConflict() {
        ApprovalRequestRepository repo = mock(ApprovalRequestRepository.class);
        AdminPrincipalResolver resolver = mock(AdminPrincipalResolver.class);
        StepUpMfaGuard stepUpGuard = mock(StepUpMfaGuard.class);
        AuditService auditService = mock(AuditService.class);
        GovernanceProperties props = new GovernanceProperties();

        UUID reqId = UUID.randomUUID();
        ApprovalRequestEntity alreadyRejected = pendingUserDeleteRequest(reqId, "maker-sub", 2L);
        alreadyRejected.setStatus(ApprovalStatus.REJECTED);
        when(repo.findById(reqId)).thenReturn(Optional.of(alreadyRejected));

        ApprovalService service = new ApprovalService(
                repo, resolver, stepUpGuard, auditService, props, List.of(), noopTxManager(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        AdminPrincipal requester = new AdminPrincipal(
                PLATFORM_ISS, "maker-sub", "maker@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, NOW.minusSeconds(30), "urn:qts:loa:2"
        );

        assertThatThrownBy(() -> service.withdraw(reqId, requester, 2L, null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void rejectRequiresNonBlankReason() {
        ApprovalRequestRepository repo = mock(ApprovalRequestRepository.class);
        AdminPrincipalResolver resolver = mock(AdminPrincipalResolver.class);
        StepUpMfaGuard stepUpGuard = mock(StepUpMfaGuard.class);
        AuditService auditService = mock(AuditService.class);
        GovernanceProperties props = new GovernanceProperties();

        ApprovalService service = new ApprovalService(
                repo, resolver, stepUpGuard, auditService, props, List.of(), noopTxManager(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        AdminPrincipal checker = new AdminPrincipal(
                PLATFORM_ISS, "checker-sub", "checker@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, NOW.minusSeconds(30), "urn:qts:loa:2"
        );

        assertThatThrownBy(() -> service.reject(UUID.randomUUID(), checker, 1L, "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reason");
    }

    @Test
    void summaryEnricherResolvesTargetAndRoleCapabilitiesAccurately() {
        TenantRepository tenantRepo = mock(TenantRepository.class);
        IdentityRecordRepository identityRepo = mock(IdentityRecordRepository.class);
        AdminBindingRepository adminBindingRepo = mock(AdminBindingRepository.class);

        TenantEntity tenant = new TenantEntity(
                TENANT_ID, "qts", "QTS Group",
                vn.company.sso.management.tenant.IsolationMode.LOGICAL_REALM,
                "https://sso.qtsgroup.vn/realms/qts", "https://sso.qtsgroup.vn",
                "sso/tenants/qts", TenantStatus.ACTIVE, false, NOW, NOW
        );
        when(tenantRepo.findAllById(any())).thenReturn(List.of(tenant));

        UUID targetId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        IdentityRecordEntity target = new IdentityRecordEntity(
                targetId, TENANT_ID, "NV-024",
                "https://sso.qtsgroup.vn/realms/qts", "kc-an-sub",
                "an.nm@qtsgroup.vn", "Nguyễn Minh An",
                IdentitySource.HRM, 1L, IdentityStatus.ACTIVE, false, NOW, NOW
        );
        when(identityRepo.findAllById(any())).thenReturn(List.of(target));

        AdminBindingEntity makerBinding = new AdminBindingEntity(
                UUID.randomUUID(), PLATFORM_ISS, "maker-sub", "superadmin",
                AdminRole.GLOBAL_ADMIN, null, true, NOW
        );
        when(adminBindingRepo.findByIssuerAndSubjectAndActiveTrue(PLATFORM_ISS, "maker-sub"))
                .thenReturn(Optional.of(makerBinding));

        ApprovalSummaryEnricher enricher = new ApprovalSummaryEnricher(
                tenantRepo, identityRepo, adminBindingRepo, new ObjectMapper()
        );

        ApprovalRequestEntity pending = pendingUserDeleteRequest(UUID.randomUUID(), "maker-sub", 1L);

        AdminPrincipal requesterViewer = new AdminPrincipal(
                PLATFORM_ISS, "maker-sub", "superadmin",
                AdminRole.GLOBAL_ADMIN, null, NOW, "urn:qts:loa:2"
        );
        AdminPrincipal approverViewer = new AdminPrincipal(
                PLATFORM_ISS, "checker-sub", "checker@qtsgroup.vn",
                AdminRole.GLOBAL_ADMIN, null, NOW, "urn:qts:loa:2"
        );

        var requesterView = enricher.enrichAll(List.of(pending), requesterViewer).get(0);
        assertThat(requesterView.targetDisplayName()).isEqualTo("Nguyễn Minh An");
        assertThat(requesterView.targetEmployeeCode()).isEqualTo("NV-024");
        assertThat(requesterView.targetEmail()).isEqualTo("an.nm@qtsgroup.vn");
        assertThat(requesterView.tenantSlug()).isEqualTo("qts");
        assertThat(requesterView.tenantDisplayName()).isEqualTo("QTS Group");
        assertThat(requesterView.requesterDisplayName()).isEqualTo("superadmin");
        assertThat(requesterView.selfRequest()).isTrue();
        assertThat(requesterView.canApprove()).isFalse();
        assertThat(requesterView.canReject()).isFalse();
        assertThat(requesterView.canWithdraw()).isTrue();

        var approverView = enricher.enrichAll(List.of(pending), approverViewer).get(0);
        assertThat(approverView.selfRequest()).isFalse();
        assertThat(approverView.canApprove()).isTrue();
        assertThat(approverView.canReject()).isTrue();
        assertThat(approverView.canWithdraw()).isFalse();
    }
}
