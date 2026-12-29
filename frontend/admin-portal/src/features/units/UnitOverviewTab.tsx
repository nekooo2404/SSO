import { type FormEvent, useState } from "react";
import { apiClient } from "../../api/client";
import type { TenantGovernanceOverview } from "../../api/types";
import { ModalDialog } from "../../components/ModalDialog";
import { StatusBadge } from "../../components/ui/StatusBadge";
import type { UnitDetailTab } from "../../domain/navigation";
import { generateStrongTempPassword } from "../../domain/security";
import type { Locale } from "../../i18n/messages";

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
  onError,
  onGoToTab
}: UnitOverviewTabProps) {
  const isVi = locale === "vi";
  const employees = Array.isArray(overview.employees) ? overview.employees : [];
  const activeCount = employees.filter((e) => e.status === "ACTIVE").length;
  const totalProfiles = employees.length;
  const seatLimit = overview.commercial?.seatLimit;
  const seatSummary = isVi
    ? `${activeCount} đang hoạt động / ${totalProfiles} hồ sơ · ${
        seatLimit ? `Giới hạn ${seatLimit}` : "Không giới hạn"
      }`
    : `${activeCount} active / ${totalProfiles} profiles · ${
        seatLimit ? `Limit ${seatLimit}` : "Unlimited"
      }`;

  const hasExistingOwner = overview.companyOwner !== null;
  const [ownerModalOpen, setOwnerModalOpen] = useState(false);
  const [ownerCode, setOwnerCode] = useState(overview.companyOwner?.employeeCode ?? "OWNER-001");
  const [ownerEmail, setOwnerEmail] = useState(overview.companyOwner?.email ?? "");
  const [ownerLastName, setOwnerLastName] = useState("");
  const [ownerFirstName, setOwnerFirstName] = useState("");
  const [ownerTempMode, setOwnerTempMode] = useState<"email" | "temp">("email");
  const [ownerTempPassword, setOwnerTempPassword] = useState("");
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmitOwner(e: FormEvent) {
    e.preventDefault();
    setSubmitting(true);
    onError(null);
    onNotice(null);
    try {
      await apiClient.provisionCompanyOwner(overview.tenantId, {
        employeeCode: ownerCode.trim(),
        email: ownerEmail.trim(),
        firstName: ownerFirstName.trim(),
        lastName: ownerLastName.trim(),
        temporaryPassword: ownerTempMode === "temp" && ownerTempPassword.trim() ? ownerTempPassword.trim() : undefined
      });
      setOwnerModalOpen(false);
      setOwnerTempPassword("");
      onNotice(
        isVi
          ? `Đã cập nhật tài khoản Chủ doanh nghiệp cho ${overview.tenantDisplayName}.`
          : `Company owner updated for ${overview.tenantDisplayName}.`
      );
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Failed to update company owner");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="space-y-5">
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
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => onGoToTab("packages")}
              className="wm-btn-secondary h-8 px-3 text-xs"
            >
              {isVi ? "Gói phần mềm" : "Packages"}
            </button>
            <button
              type="button"
              onClick={() => onGoToTab("branding")}
              className="wm-btn-secondary h-8 px-3 text-xs"
            >
              {isVi ? "Thương hiệu & MFA" : "Branding & MFA"}
            </button>
          </div>
        </div>
        <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3.5 py-2.5 text-xs text-[var(--text-secondary)]">
          {overview.governanceMode === "SINGLE_APP_OWNER"
            ? isVi
              ? "Đơn vị đang dùng 1 phần mềm nên Chủ doanh nghiệp trực tiếp quản trị phần mềm này. Khi bật phần mềm thứ 2, hệ thống tự mở chế độ ủy quyền Admin theo từng phần mềm."
              : "Single-app mode: Company Owner directly administers the active product."
            : isVi
              ? "Chế độ đa phần mềm: Chủ doanh nghiệp có thể ủy quyền Quản trị viên riêng cho từng phần mềm tại tab Gói phần mềm."
              : "Multi-app mode: Company Owner can delegate per-product administrators."}
        </div>
      </section>

      {/* Company Owner Card (Explicit Invite vs Replace clarity per A19) */}
      <section className="wm-card p-5 space-y-3">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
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
            </div>
            {overview.companyOwner ? (
              <div className="text-xs text-[var(--text-secondary)] space-y-0.5">
                <div className="font-semibold text-[var(--text-primary)]">
                  {overview.companyOwner.fullName}
                </div>
                <div>
                  {overview.companyOwner.email} ·{" "}
                  <span className="font-mono">{overview.companyOwner.employeeCode}</span>
                </div>
              </div>
            ) : (
              <p className="m-0 text-xs text-[var(--text-secondary)]">
                {isVi
                  ? "Chưa có tài khoản Chủ doanh nghiệp để tự quản lý nhân sự và phân quyền cho đơn vị này."
                  : "No Company Owner assigned yet for this unit."}
              </p>
            )}
          </div>
          {isGlobalAdmin && (
            <button
              type="button"
              onClick={() => {
                setOwnerCode(overview.companyOwner?.employeeCode ?? "OWNER-001");
                setOwnerEmail(overview.companyOwner?.email ?? "");
                const parts = (overview.companyOwner?.fullName ?? "").trim().split(/\s+/);
                setOwnerFirstName(parts.length > 0 ? parts[parts.length - 1] : "");
                setOwnerLastName(parts.length > 1 ? parts.slice(0, -1).join(" ") : "");
                setOwnerModalOpen(true);
              }}
              className="wm-btn-secondary h-9 px-3.5 text-xs"
            >
              {hasExistingOwner
                ? isVi
                  ? "Thay đổi / Cập nhật chủ doanh nghiệp"
                  : "Replace / Update Company Owner"
                : isVi
                  ? "Mời chủ doanh nghiệp"
                  : "Invite Company Owner"}
            </button>
          )}
        </div>
      </section>

      <ModalDialog
        open={ownerModalOpen}
        title={
          hasExistingOwner
            ? isVi
              ? "Thay đổi / Cập nhật Chủ doanh nghiệp"
              : "Replace / Update Company Owner"
            : isVi
              ? "Mời Chủ doanh nghiệp"
              : "Invite Company Owner"
        }
        onClose={() => setOwnerModalOpen(false)}
      >
        <form onSubmit={(e) => void handleSubmitOwner(e)} className="space-y-4">
          {hasExistingOwner && overview.companyOwner && (
            <div className="wm-alert-warning px-3.5 py-2.5 text-xs space-y-1">
              <div className="font-semibold">
                {isVi
                  ? `Chủ doanh nghiệp hiện tại: ${overview.companyOwner.fullName} (${overview.companyOwner.email})`
                  : `Current owner: ${overview.companyOwner.fullName} (${overview.companyOwner.email})`}
              </div>
              <div>
                {isVi
                  ? "Nếu giữ nguyên email hiện tại, hệ thống sẽ cập nhật hồ sơ/mật khẩu tạm cho chủ cũ. Nếu nhập email mới, người mới sẽ được cấp quyền Chủ doanh nghiệp của đơn vị này."
                  : "Keeping the same email updates the current owner; entering a new email grants Company Owner role to the new account."}
              </div>
            </div>
          )}

          <div className="grid gap-3 sm:grid-cols-2">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Họ và tên đệm *" : "Last / Middle name *"}
              </span>
              <input
                type="text"
                required
                value={ownerLastName}
                onChange={(e) => setOwnerLastName(e.target.value)}
                placeholder="Bùi Đức"
                className="wm-input"
              />
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Tên *" : "First name *"}
              </span>
              <input
                type="text"
                required
                value={ownerFirstName}
                onChange={(e) => setOwnerFirstName(e.target.value)}
                placeholder="Hòa"
                className="wm-input"
              />
            </label>
          </div>

          <div className="grid gap-3 sm:grid-cols-2">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Mã nhân sự *" : "Employee code *"}
              </span>
              <input
                type="text"
                required
                value={ownerCode}
                onChange={(e) => setOwnerCode(e.target.value)}
                className="wm-input font-mono"
              />
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">Email *</span>
              <input
                type="email"
                required
                value={ownerEmail}
                onChange={(e) => setOwnerEmail(e.target.value)}
                className="wm-input"
              />
            </label>
          </div>

          <fieldset className="space-y-2 rounded-lg border border-[var(--border-subtle)] p-3 text-xs">
            <legend className="px-1 font-medium text-[var(--text-secondary)]">
              {isVi ? "Cách kích hoạt đăng nhập" : "Activation method"}
            </legend>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="owner-activation"
                checked={ownerTempMode === "email"}
                onChange={() => setOwnerTempMode("email")}
              />
              <span>{isVi ? "Gửi email kích hoạt cho người dùng tự đặt mật khẩu" : "Send activation email"}</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="owner-activation"
                checked={ownerTempMode === "temp"}
                onChange={() => setOwnerTempMode("temp")}
              />
              <span>{isVi ? "Đặt mật khẩu tạm ngay (bắt buộc đổi ở lần đăng nhập đầu)" : "Set temporary password now"}</span>
            </label>
            {ownerTempMode === "temp" && (
              <div className="mt-2 flex items-center gap-2">
                <input
                  type="text"
                  required
                  minLength={12}
                  value={ownerTempPassword}
                  onChange={(e) => setOwnerTempPassword(e.target.value)}
                  placeholder={isVi ? "Tối thiểu 12 ký tự (chữ hoa, thường, số, ký tự đặc biệt)" : "Min 12 chars with upper, lower, digit, symbol"}
                  className="wm-input flex-1 font-mono"
                />
                <button
                  type="button"
                  onClick={() => setOwnerTempPassword(generateStrongTempPassword())}
                  className="wm-btn-secondary h-9 shrink-0 px-3 text-xs"
                >
                  {isVi ? "Tạo ngẫu nhiên" : "Generate"}
                </button>
              </div>
            )}
          </fieldset>

          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setOwnerModalOpen(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {isVi ? "Hủy" : "Cancel"}
            </button>
            <button
              type="submit"
              disabled={submitting}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {submitting
                ? isVi
                  ? "Đang lưu..."
                  : "Saving..."
                : hasExistingOwner
                  ? isVi
                    ? "Xem lại & Lưu thay đổi chủ"
                    : "Save owner changes"
                  : isVi
                    ? "Mời chủ doanh nghiệp"
                    : "Invite owner"}
            </button>
          </div>
        </form>
      </ModalDialog>
    </div>
  );
}
