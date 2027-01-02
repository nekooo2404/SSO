import { useState } from "react";
import { apiClient } from "../../api/client";
import type { TenantGovernanceOverview } from "../../api/types";
import { CredentialsHandoffCard } from "../../components/ui/CredentialsHandoffCard";
import { StatusBadge } from "../../components/ui/StatusBadge";
import type { UnitDetailTab } from "../../domain/navigation";
import type { IssuedCredentialsInfo } from "../../domain/onboarding";
import { generateStrongTempPassword } from "../../domain/security";
import type { Locale } from "../../i18n/messages";
import { CompanyOwnerModal } from "./CompanyOwnerModal";

interface UnitOverviewTabProps {
  locale: Locale;
  isGlobalAdmin: boolean;
  overview: TenantGovernanceOverview;
  onRefresh: () => Promise<void>;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
  onGoToTab: (tab: UnitDetailTab) => void;
}

export function UnitOverviewTab({
  locale,
  isGlobalAdmin,
  overview,
  onRefresh,
  onNotice,
  onError
}: UnitOverviewTabProps) {
  const isVi = locale === "vi";
  const employees = Array.isArray(overview.employees) ? overview.employees : [];
  const activeFromEmployees = employees.filter((e) => e.status === "ACTIVE").length;
  const activeCount = overview.commercial?.activeSeats ?? activeFromEmployees;
  const totalProfiles = employees.length;
  const seatLimit = overview.commercial?.seatLimit;
  const seatSummary = isGlobalAdmin
    ? isVi
      ? `${activeCount} nhân sự đang hoạt động · ${
          seatLimit ? `Giới hạn ${seatLimit}` : "Không giới hạn"
        }`
      : `${activeCount} active seats · ${seatLimit ? `Limit ${seatLimit}` : "Unlimited"}`
    : isVi
      ? `${activeFromEmployees} đang hoạt động / ${totalProfiles} hồ sơ · ${
          seatLimit ? `Giới hạn ${seatLimit}` : "Không giới hạn"
        }`
      : `${activeFromEmployees} active / ${totalProfiles} profiles · ${
          seatLimit ? `Limit ${seatLimit}` : "Unlimited"
        }`;

  const hasExistingOwner = overview.companyOwner !== null;
  const [ownerModalOpen, setOwnerModalOpen] = useState(false);
  const [issuedCredentials, setIssuedCredentials] = useState<IssuedCredentialsInfo | null>(null);
  const [resettingPwd, setResettingPwd] = useState(false);

  async function handleQuickResetOwnerPassword() {
    const owner = overview.companyOwner;
    if (!owner?.identityId) return;
    setResettingPwd(true);
    onError(null);
    onNotice(null);
    try {
      const nextPwd = generateStrongTempPassword();
      await apiClient.setEmployeeTemporaryPassword(overview.tenantId, owner.identityId, nextPwd);
      setIssuedCredentials({
        fullName: owner.fullName,
        email: owner.email,
        unitSlug: overview.tenantSlug,
        unitName: overview.tenantDisplayName,
        tempPassword: nextPwd
      });
      onNotice(
        isVi
          ? `Đã tạo mật khẩu tạm mới cho Chủ doanh nghiệp ${owner.fullName}.`
          : `New temporary password issued for ${owner.fullName}.`
      );
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Failed to reset temporary password");
    } finally {
      setResettingPwd(false);
    }
  }

  return (
    <div className="space-y-5">
      {issuedCredentials && (
        <CredentialsHandoffCard
          locale={locale}
          credentials={issuedCredentials}
          onDismiss={() => setIssuedCredentials(null)}
        />
      )}

      {/* Seat & Plan Summary */}
      <section className="wm-card p-5 space-y-3">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <div className="text-xs font-medium text-[var(--text-secondary)]">
              {isVi ? "Tình trạng nhân sự & gói dịch vụ" : "Seats & Plan"}
            </div>
            <div className="text-base font-semibold text-[var(--text-primary)] tabular-nums">
              {seatSummary}
            </div>
            <div className="text-xs text-[var(--text-secondary)]">
              {isVi ? "Tên miền email nhận diện:" : "Allowed email domains:"}{" "}
              <strong className="font-medium text-[var(--text-primary)]">
                {overview.commercial?.allowedEmailDomains?.length
                  ? overview.commercial.allowedEmailDomains.join(", ")
                  : isVi
                    ? "Không giới hạn"
                    : "Any domain"}
              </strong>
            </div>
          </div>
        </div>
        <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3.5 py-2 text-xs text-[var(--text-secondary)]">
          {overview.governanceMode === "NO_APPS"
            ? isVi
              ? "Chưa kích hoạt phần mềm nào cho đơn vị này."
              : "No software packages enabled for this unit yet."
            : overview.governanceMode === "SINGLE_APP_OWNER"
              ? isVi
                ? "Chế độ 1 phần mềm — Chủ doanh nghiệp quản trị trực tiếp."
                : "Single-app mode: Company Owner directly administers the product."
              : isVi
                ? "Chế độ đa phần mềm — Có thể ủy quyền Admin riêng cho từng phần mềm."
                : "Multi-app mode: per-product administrators supported."}
        </div>
      </section>

      {/* Company Owner Card */}
      <section className="wm-card p-5 space-y-3">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                {isVi ? "Tài khoản Chủ doanh nghiệp" : "Company Owner"}
              </h2>
              <StatusBadge
                tone={hasExistingOwner ? "blue" : "amber"}
                label={
                  hasExistingOwner
                    ? isVi
                      ? "Đã chỉ định"
                      : "Assigned"
                    : isVi
                      ? "Chưa có chủ doanh nghiệp"
                      : "Unassigned"
                }
              />
              {overview.companyOwner?.tempPasswordPending && (
                <StatusBadge
                  tone="amber"
                  label={isVi ? "Chờ đổi mật khẩu" : "Temp password pending"}
                />
              )}
            </div>
            {overview.companyOwner ? (
              <div className="text-xs text-[var(--text-secondary)] space-y-0.5">
                <div className="font-semibold text-[var(--text-primary)]">
                  {overview.companyOwner.fullName}
                </div>
                <div>
                  {overview.companyOwner.email}
                  {overview.companyOwner.employeeCode && (
                    <>
                      {" "}
                      · <span className="font-mono">{overview.companyOwner.employeeCode}</span>
                    </>
                  )}
                </div>
              </div>
            ) : (
              <p className="m-0 text-xs text-[var(--text-secondary)]">
                {isVi
                  ? "Chưa có tài khoản Chủ doanh nghiệp để tự quản lý nhân sự cho đơn vị này."
                  : "No Company Owner assigned yet for this unit."}
              </p>
            )}
          </div>
          {isGlobalAdmin && (
            <div className="flex flex-wrap items-center gap-2">
              {overview.companyOwner?.identityId && (
                <button
                  type="button"
                  disabled={resettingPwd}
                  data-testid="quick-reset-owner-password-btn"
                  onClick={() => void handleQuickResetOwnerPassword()}
                  className="wm-btn-secondary h-9 px-3 text-xs"
                >
                  {resettingPwd
                    ? isVi
                      ? "Đang cấp..."
                      : "Issuing..."
                    : isVi
                      ? "Cấp nhanh mật khẩu tạm"
                      : "Quick temp password"}
                </button>
              )}
              <button
                type="button"
                onClick={() => setOwnerModalOpen(true)}
                className={
                  hasExistingOwner
                    ? "wm-btn-secondary h-9 px-3.5 text-xs"
                    : "wm-btn-primary h-9 px-3.5 text-xs"
                }
              >
                {hasExistingOwner
                  ? isVi
                    ? "Thay đổi / Cập nhật chủ doanh nghiệp"
                    : "Replace / Update Company Owner"
                  : isVi
                    ? "Mời chủ doanh nghiệp"
                    : "Invite Company Owner"}
              </button>
            </div>
          )}
        </div>
      </section>

      <CompanyOwnerModal
        open={ownerModalOpen}
        locale={locale}
        fixedUnit={{
          id: overview.tenantId,
          slug: overview.tenantSlug,
          displayName: overview.tenantDisplayName,
          existingOwner: overview.companyOwner
        }}
        onClose={() => setOwnerModalOpen(false)}
        onError={(msg) => onError(msg)}
        onSuccess={async (res) => {
          setIssuedCredentials(res.credentials);
          onNotice(
            isVi
              ? `Đã cập nhật tài khoản Chủ doanh nghiệp (${res.fullName}) cho ${res.unitName}.`
              : `Company owner (${res.fullName}) updated for ${res.unitName}.`
          );
          await onRefresh();
        }}
      />
    </div>
  );
}
