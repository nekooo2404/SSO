package vn.company.sso.management.governance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vn.company.sso.management.identity.IdentityRecordEntity;
import vn.company.sso.management.identity.IdentityRecordRepository;
import vn.company.sso.management.security.AdminBindingEntity;
import vn.company.sso.management.security.AdminBindingRepository;
import vn.company.sso.management.security.AdminPrincipal;
import vn.company.sso.management.security.AdminRole;
import vn.company.sso.management.tenant.TenantEntity;
import vn.company.sso.management.tenant.TenantRepository;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Enriches raw ApprovalRequestEntity rows with human-readable target/unit/actor labels
 * and viewer-specific 4-eyes capability flags so the UI never displays raw UUIDs or broken actions.
 */
@Component
public class ApprovalSummaryEnricher {

    private final TenantRepository tenantRepository;
    private final IdentityRecordRepository identityRecordRepository;
    private final AdminBindingRepository adminBindingRepository;
    private final ObjectMapper objectMapper;

    public ApprovalSummaryEnricher(
            TenantRepository tenantRepository,
            IdentityRecordRepository identityRecordRepository,
            AdminBindingRepository adminBindingRepository,
            ObjectMapper objectMapper
    ) {
        this.tenantRepository = Objects.requireNonNull(tenantRepository);
        this.identityRecordRepository = Objects.requireNonNull(identityRecordRepository);
        this.adminBindingRepository = Objects.requireNonNull(adminBindingRepository);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public List<ApprovalController.ApprovalRequestResponse> enrichAll(
            List<ApprovalRequestEntity> entities,
            AdminPrincipal viewer
    ) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }

        Set<UUID> tenantIds = new HashSet<>();
        Set<UUID> identityIds = new HashSet<>();
        for (ApprovalRequestEntity entity : entities) {
            if (entity.getTenantId() != null) {
                tenantIds.add(entity.getTenantId());
            }
            UUID parsedTarget = tryParseUuid(entity.getTargetId());
            if (parsedTarget != null && entity.getActionType() == ActionType.USER_DELETE) {
                identityIds.add(parsedTarget);
            }
        }

        Map<UUID, TenantEntity> tenantsById = new HashMap<>();
        if (!tenantIds.isEmpty()) {
            for (TenantEntity t : tenantRepository.findAllById(tenantIds)) {
                tenantsById.put(t.getId(), t);
            }
        }

        Map<UUID, IdentityRecordEntity> identitiesById = new HashMap<>();
        if (!identityIds.isEmpty()) {
            for (IdentityRecordEntity id : identityRecordRepository.findAllById(identityIds)) {
                identitiesById.put(id.getId(), id);
            }
        }

        Map<String, String> actorDisplayCache = new HashMap<>();
        return entities.stream()
                .map(entity -> enrichOne(entity, viewer, tenantsById, identitiesById, actorDisplayCache))
                .toList();
    }

    public ApprovalController.ApprovalRequestResponse enrichOne(
            ApprovalRequestEntity entity,
            AdminPrincipal viewer
    ) {
        return enrichAll(List.of(entity), viewer).get(0);
    }

    private ApprovalController.ApprovalRequestResponse enrichOne(
            ApprovalRequestEntity entity,
            AdminPrincipal viewer,
            Map<UUID, TenantEntity> tenantsById,
            Map<UUID, IdentityRecordEntity> identitiesById,
            Map<String, String> actorDisplayCache
    ) {
        JsonNode payload = parsePayload(entity.getPayloadJson());
        TenantEntity tenant = entity.getTenantId() != null ? tenantsById.get(entity.getTenantId()) : null;
        UUID targetUuid = tryParseUuid(entity.getTargetId());
        IdentityRecordEntity identity = targetUuid != null ? identitiesById.get(targetUuid) : null;

        String tenantSlug = tenant != null ? tenant.getSlug() : firstText(payload, "slug", "tenantSlug");
        String tenantDisplayName = tenant != null
                ? tenant.getDisplayName()
                : firstText(payload, "displayName", "tenantDisplayName", "slug");

        String targetDisplayName = resolveTargetDisplayName(entity, identity, tenant, payload);
        String targetEmployeeCode = identity != null
                ? identity.getEmployeeCode()
                : firstText(payload, "employeeCode", "code");
        String targetEmail = identity != null
                ? identity.getEmail()
                : firstText(payload, "email");

        String requesterDisplayName = resolveActorDisplay(entity.getRequesterIss(), entity.getRequesterSub(), actorDisplayCache);
        String approverDisplayName = StringUtils.hasText(entity.getApproverSub())
                ? resolveActorDisplay(entity.getApproverIss(), entity.getApproverSub(), actorDisplayCache)
                : null;

        boolean isSelfRequest = viewer != null
                && Objects.equals(viewer.subject(), entity.getRequesterSub())
                && (entity.getRequesterIss() == null || Objects.equals(viewer.issuer(), entity.getRequesterIss()));
        boolean isPending = entity.getStatus() == ApprovalStatus.PENDING;
        boolean checkerRoleEligible = viewer != null && isCheckerRoleAllowed(entity.getActionType(), viewer.role());
        boolean canApprove = isPending && !isSelfRequest && checkerRoleEligible;
        boolean canReject = canApprove;
        boolean canWithdraw = isPending && isSelfRequest;

        String actionImpactSummary = buildImpactSummary(entity.getActionType(), targetDisplayName, tenantDisplayName);

        return new ApprovalController.ApprovalRequestResponse(
                entity.getId(),
                entity.getOperationId(),
                entity.getActionType(),
                entity.getTenantId(),
                entity.getTargetId(),
                entity.getPayloadJson(),
                entity.getStatus(),
                entity.getRequesterIss(),
                entity.getRequesterSub(),
                entity.getApproverIss(),
                entity.getApproverSub(),
                entity.getDecisionReason(),
                entity.getExpiresAt(),
                entity.getVersion(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                targetDisplayName,
                targetEmail,
                targetEmployeeCode,
                tenantSlug,
                tenantDisplayName,
                requesterDisplayName,
                approverDisplayName,
                actionImpactSummary,
                isSelfRequest,
                canApprove,
                canReject,
                canWithdraw
        );
    }

    private String resolveTargetDisplayName(
            ApprovalRequestEntity entity,
            IdentityRecordEntity identity,
            TenantEntity tenant,
            JsonNode payload
    ) {
        if (identity != null && StringUtils.hasText(identity.getFullName())) {
            return identity.getFullName();
        }
        return switch (entity.getActionType()) {
            case USER_DELETE -> firstNonBlank(
                    firstText(payload, "fullName", "displayName", "email", "employeeCode"),
                    entity.getTargetId()
            );
            case TENANT_CREATE, TENANT_DELETE -> firstNonBlank(
                    firstText(payload, "displayName", "slug"),
                    tenant != null ? tenant.getDisplayName() : null,
                    entity.getTargetId()
            );
            case APP_REGISTER, APP_IP_CHANGE, APP_OFFBOARD -> firstNonBlank(
                    firstText(payload, "displayName", "clientId", "appName"),
                    entity.getTargetId()
            );
        };
    }

    private String resolveActorDisplay(String issuer, String subject, Map<String, String> cache) {
        if (!StringUtils.hasText(subject)) {
            return null;
        }
        if ("auto-approve".equals(subject)) {
            return "Tự động duyệt";
        }
        String key = (issuer != null ? issuer : "") + "|" + subject;
        return cache.computeIfAbsent(key, ignored -> {
            if (StringUtils.hasText(issuer)) {
                return adminBindingRepository.findByIssuerAndSubjectAndActiveTrue(issuer, subject)
                        .map(AdminBindingEntity::getEmail)
                        .filter(StringUtils::hasText)
                        .orElse(subject);
            }
            return subject;
        });
    }

    private static boolean isCheckerRoleAllowed(ActionType actionType, AdminRole role) {
        if (role == null) {
            return false;
        }
        return switch (actionType) {
            case TENANT_CREATE, TENANT_DELETE, APP_REGISTER, APP_IP_CHANGE, APP_OFFBOARD ->
                    role == AdminRole.GLOBAL_ADMIN || role == AdminRole.SECURITY_APPROVER;
            case USER_DELETE -> role == AdminRole.TENANT_ADMIN || role == AdminRole.GLOBAL_ADMIN;
        };
    }

    private static String buildImpactSummary(ActionType actionType, String targetName, String tenantName) {
        String target = StringUtils.hasText(targetName) ? targetName : "đối tượng đã chọn";
        String unitSuffix = StringUtils.hasText(tenantName) ? " (" + tenantName + ")" : "";
        return switch (actionType) {
            case USER_DELETE -> "Xóa tài khoản đăng nhập SSO của " + target + unitSuffix;
            case TENANT_CREATE -> "Khởi tạo đơn vị mới " + target;
            case TENANT_DELETE -> "Ngừng hoạt động đơn vị " + target;
            case APP_REGISTER -> "Đăng ký ứng dụng kết nối " + target + unitSuffix;
            case APP_IP_CHANGE -> "Thay đổi cấu hình IP/CIDR cho ứng dụng " + target + unitSuffix;
            case APP_OFFBOARD -> "Ngắt kết nối ứng dụng " + target + unitSuffix;
        };
    }

    private JsonNode parsePayload(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String firstText(JsonNode node, String... keys) {
        if (node == null || !node.isObject()) {
            return null;
        }
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child != null && child.isTextual() && StringUtils.hasText(child.asText())) {
                return child.asText().trim();
            }
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (StringUtils.hasText(v)) {
                return v.trim();
            }
        }
        return null;
    }

    private static UUID tryParseUuid(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
