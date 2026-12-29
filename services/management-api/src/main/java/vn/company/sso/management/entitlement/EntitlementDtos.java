package vn.company.sso.management.entitlement;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import vn.company.sso.management.identity.IdentityStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class EntitlementDtos {

    private EntitlementDtos() {
    }

    public record CatalogFeature(
            String code,
            String name
    ) {
    }

    public record CatalogModule(
            String code,
            String name,
            boolean core,
            List<CatalogFeature> features
    ) {
    }

    public record ProductCatalogResponse(
            String productCode,
            String displayName,
            String description,
            List<CatalogModule> modules,
            boolean active,
            Instant updatedAt
    ) {
    }

    public record UpsertProductCatalogRequest(
            @NotBlank String productCode,
            @NotBlank String displayName,
            String description,
            @NotNull List<CatalogModule> modules,
            Boolean active
    ) {
    }

    public record CompanyOwnerSummary(
            UUID bindingId,
            UUID identityId,
            String employeeCode,
            String issuer,
            String subject,
            String email,
            String fullName,
            boolean primaryOwner,
            boolean tempPasswordPending
    ) {
        public CompanyOwnerSummary(
                UUID bindingId,
                UUID identityId,
                String employeeCode,
                String issuer,
                String subject,
                String email,
                String fullName,
                boolean primaryOwner
        ) {
            this(bindingId, identityId, employeeCode, issuer, subject, email, fullName, primaryOwner, false);
        }
    }

    public record AppAdminAssignment(
            UUID identityId,
            String employeeCode,
            String issuer,
            String subject,
            String email,
            String fullName,
            boolean autoInherited,
            boolean implicitSingleAppOwner
    ) {
    }

    public record TenantProductEntitlementView(
            String productCode,
            String displayName,
            boolean enabled,
            List<String> enabledModules,
            List<String> enabledFeatures,
            List<AppAdminAssignment> appAdmins,
            Long version,
            Instant updatedAt
    ) {
    }

    public record UserEffectiveGrantView(
            String productCode,
            String appRole,
            boolean active,
            List<String> grantedModules,
            List<String> grantedFeatures,
            List<String> effectiveModules,
            List<String> effectiveFeatures,
            boolean isAppAdmin,
            Instant updatedAt
    ) {
    }

    public record EmployeeGovernanceView(
            UUID identityId,
            String employeeCode,
            String issuer,
            String subject,
            String email,
            String fullName,
            IdentityStatus status,
            boolean companyOwner,
            List<String> adminOfProducts,
            List<UserEffectiveGrantView> grants,
            boolean tempPasswordPending,
            boolean globalAdmin
    ) {
        public EmployeeGovernanceView(
                UUID identityId,
                String employeeCode,
                String issuer,
                String subject,
                String email,
                String fullName,
                IdentityStatus status,
                boolean companyOwner,
                List<String> adminOfProducts,
                List<UserEffectiveGrantView> grants
        ) {
            this(identityId, employeeCode, issuer, subject, email, fullName, status, companyOwner, adminOfProducts, grants, false, false);
        }

        public EmployeeGovernanceView(
                UUID identityId,
                String employeeCode,
                String issuer,
                String subject,
                String email,
                String fullName,
                IdentityStatus status,
                boolean companyOwner,
                List<String> adminOfProducts,
                List<UserEffectiveGrantView> grants,
                boolean tempPasswordPending
        ) {
            this(identityId, employeeCode, issuer, subject, email, fullName, status, companyOwner, adminOfProducts, grants, tempPasswordPending, false);
        }
    }

    public record CommercialProfileSummary(
            String commercialStatus,
            Integer seatLimit,
            long activeSeats,
            boolean seatWarning,
            Instant expiresAt,
            int gracePeriodDays,
            Instant graceEndsAt,
            List<String> allowedEmailDomains,
            String logoUrl,
            String primaryColor
    ) {
    }

    public record UpdateCommercialProfileRequest(
            Integer seatLimit,
            Instant expiresAt,
            Integer gracePeriodDays,
            List<String> allowedEmailDomains,
            String logoUrl,
            String primaryColor
    ) {
    }

    public record AccessRequestView(
            UUID id,
            UUID tenantId,
            String tenantSlug,
            String requestScope,
            UUID requesterIdentityId,
            String requesterEmail,
            String requesterName,
            String productCode,
            String moduleCode,
            String featureCode,
            String reason,
            String status,
            String decidedBySub,
            String decisionNote,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record SubmitAccessRequestCmd(
            @NotBlank String tenantSlug,
            @NotBlank String requesterEmail,
            String requesterName,
            @NotBlank String productCode,
            String moduleCode,
            String featureCode,
            String reason
    ) {
    }

    public record DecideAccessRequestBody(
            boolean approve,
            String decisionNote
    ) {
    }

    public record TenantGovernanceOverview(
            UUID tenantId,
            String tenantSlug,
            String tenantDisplayName,
            GovernanceMode governanceMode,
            int activeProductCount,
            boolean canDelegateAppAdmins,
            CommercialProfileSummary commercial,
            CompanyOwnerSummary companyOwner,
            List<TenantProductEntitlementView> entitlements,
            List<EmployeeGovernanceView> employees
    ) {
    }

    public record ProvisionCompanyOwnerRequest(
            @NotBlank String employeeCode,
            @NotBlank @Email String email,
            @NotBlank String firstName,
            @NotBlank String lastName,
            List<UpsertTenantEntitlementRequest> initialEntitlements,
            String temporaryPassword
    ) {
        public ProvisionCompanyOwnerRequest(
                String employeeCode,
                String email,
                String firstName,
                String lastName,
                List<UpsertTenantEntitlementRequest> initialEntitlements
        ) {
            this(employeeCode, email, firstName, lastName, initialEntitlements, null);
        }
    }

    public record UpsertTenantEntitlementRequest(
            String productCode,
            boolean enabled,
            List<String> enabledModules,
            List<String> enabledFeatures
    ) {
    }

    public record SetAppAdminsRequest(
            @NotNull List<UUID> identityIds
    ) {
    }

    public record CreateCoreHrmEmployeeRequest(
            @NotBlank String employeeCode,
            @NotBlank @Email String email,
            @NotBlank String firstName,
            @NotBlank String lastName,
            List<UpsertUserGrantRequest> initialGrants,
            String temporaryPassword
    ) {
        public CreateCoreHrmEmployeeRequest(
                String employeeCode,
                String email,
                String firstName,
                String lastName,
                List<UpsertUserGrantRequest> initialGrants
        ) {
            this(employeeCode, email, firstName, lastName, initialGrants, null);
        }
    }

    public record UpdateCoreHrmEmployeeRequest(
            @Email String email,
            String firstName,
            String lastName
    ) {
    }

    public record SetTemporaryPasswordRequest(
            @NotBlank String temporaryPassword
    ) {
    }

    public record UpsertUserGrantRequest(
            @NotBlank String productCode,
            String appRole,
            boolean active,
            List<String> grantedModules,
            List<String> grantedFeatures
    ) {
    }

    public record SiloSnapshotRequest(
            @NotBlank String tenantSlug,
            @NotBlank String productCode
    ) {
    }

    public record SiloUserEntitlementItem(
            String issuer,
            String subject,
            String employeeCode,
            String email,
            String fullName,
            String status,
            boolean companyOwner,
            boolean appAdmin,
            String appRole,
            List<String> effectiveModules,
            List<String> effectiveFeatures
    ) {
    }

    public record SiloEntitlementSnapshotResponse(
            UUID tenantId,
            String tenantSlug,
            String productCode,
            GovernanceMode governanceMode,
            int activeProductCount,
            boolean productEnabled,
            List<String> enabledModules,
            List<String> enabledFeatures,
            CommercialProfileSummary commercial,
            CompanyOwnerSummary companyOwner,
            List<AppAdminAssignment> effectiveAppAdmins,
            List<SiloUserEntitlementItem> users,
            Instant generatedAt
    ) {
    }
}
