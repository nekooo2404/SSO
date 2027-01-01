import { type FormEvent, useEffect, useState } from "react";
import { apiClient } from "../../api/client";
import type { CompanyOwnerSummary, TenantResponse } from "../../api/types";
import { ModalDialog } from "../../components/ModalDialog";
import { SelectMenu } from "../../components/ui/SelectMenu";
import {
  splitVietnameseFullName,
  type IssuedCredentialsInfo
} from "../../domain/onboarding";
import { generateStrongTempPassword } from "../../domain/security";
import type { Locale } from "../../i18n/messages";

interface CompanyOwnerModalProps {
  open: boolean;
  locale: Locale;
  /** Fixed unit mode (inside UnitOverviewTab) */
  fixedUnit?: {
    id: string;
    slug: string;
    displayName: string;
    existingOwner: CompanyOwnerSummary | null;
  };
  /** Multi-unit selector mode (inside PeoplePage for Global Admin) */
  selectableUnits?: TenantResponse[];
  defaultUnitId?: string;
  onClose: () => void;
  onSuccess: (result: {
    unitName: string;
    unitSlug: string;
    fullName: string;
    email: string;
    credentials: IssuedCredentialsInfo | null;
  }) => Promise<void> | void;
  onError?: (message: string) => void;
}

export function CompanyOwnerModal({
  open,
  locale,
  fixedUnit,
  selectableUnits,
  defaultUnitId,
  onClose,
  onSuccess,
  onError
}: CompanyOwnerModalProps) {
  const isVi = locale === "vi";
  const activeSelectable = (selectableUnits ?? []).filter((t) => t.status === "ACTIVE");

  const [selectedTenantId, setSelectedTenantId] = useState("");
  const [fullName, setFullName] = useState("");
  const [email, setEmail] = useState("");
  const [employeeCode, setEmployeeCode] = useState("");
  const [activationMode, setActivationMode] = useState<"temp" | "email">("temp");
  const [tempPassword, setTempPassword] = useState(() => generateStrongTempPassword());
  const [submitting, setSubmitting] = useState(false);
  const [localError, setLocalError] = useState<string | null>(null);

  const existingOwner = fixedUnit?.existingOwner ?? null;
  const hasExistingOwner = existingOwner !== null;

  useEffect(() => {
    if (!open) return;
    setLocalError(null);
    setActivationMode("temp");
    setTempPassword(generateStrongTempPassword());

    if (fixedUnit) {
      setSelectedTenantId(fixedUnit.id);
      setFullName(fixedUnit.existingOwner?.fullName ?? "");
      setEmail(fixedUnit.existingOwner?.email ?? "");
      setEmployeeCode(fixedUnit.existingOwner?.employeeCode ?? "");
    } else {
      const initialId =
        defaultUnitId && activeSelectable.some((t) => t.id === defaultUnitId)
          ? defaultUnitId
          : activeSelectable[0]?.id ?? "";
      setSelectedTenantId(initialId);
      setFullName("");
      setEmail("");
      setEmployeeCode("");
    }
  }, [open, fixedUnit?.id, fixedUnit?.existingOwner?.email, defaultUnitId]);

  const targetUnit = fixedUnit
    ? { id: fixedUnit.id, slug: fixedUnit.slug, displayName: fixedUnit.displayName }
    : activeSelectable.find((t) => t.id === selectedTenantId) ?? null;

  const isUpdatingSameOwner =
    Boolean(existingOwner?.email) &&
    email.trim().toLowerCase() === existingOwner?.email.trim().toLowerCase();

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setLocalError(null);

    if (!targetUnit) {
      setLocalError(isVi ? "Vui lòng chọn doanh nghiệp." : "Please select a company.");
      return;
    }

    const cleanFullName = fullName.trim();
    const cleanEmail = email.trim().toLowerCase();
    const { lastName, firstName } = splitVietnameseFullName(cleanFullName);
    if (!firstName || !lastName) {
      setLocalError(isVi ? "Vui lòng nhập họ và tên Chủ doanh nghiệp." : "Please enter full name.");
      return;
    }

    const chosenTempPwd =
      activationMode === "temp" && tempPassword.trim() ? tempPassword.trim() : undefined;

    setSubmitting(true);
    try {
      await apiClient.provisionCompanyOwner(targetUnit.id, {
        employeeCode: employeeCode.trim() || (isUpdatingSameOwner ? existingOwner?.employeeCode ?? "" : ""),
        email: cleanEmail,
        firstName,
        lastName,
        temporaryPassword: chosenTempPwd
      });

      const credentials: IssuedCredentialsInfo | null = chosenTempPwd
        ? {
            fullName: cleanFullName,
            email: cleanEmail,
            unitSlug: targetUnit.slug,
            unitName: targetUnit.displayName,
            tempPassword: chosenTempPwd
          }
        : null;

      onClose();
      await onSuccess({
        unitName: targetUnit.displayName,
        unitSlug: targetUnit.slug,
        fullName: cleanFullName,
        email: cleanEmail,
        credentials
      });
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Failed to save company owner";
      setLocalError(msg);
      onError?.(msg);
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <ModalDialog
      open={open}
      title={
        hasExistingOwner
          ? isVi
            ? "Thay đổi / Cập nhật Chủ doanh nghiệp"
            : "Replace / Update Company Owner"
          : isVi
            ? "Cấp tài khoản Chủ doanh nghiệp"
            : "Provision Company Owner"
      }
      subtitle={
        targetUnit
          ? isVi
            ? `Doanh nghiệp: ${targetUnit.displayName} (${targetUnit.slug})`
            : `Company: ${targetUnit.displayName} (${targetUnit.slug})`
          : undefined
      }
      onClose={onClose}
    >
      <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4">
        {localError && (
          <div role="alert" className="wm-alert-error px-3.5 py-2.5 text-xs">
            {localError}
          </div>
        )}

        {!fixedUnit && (
          <div className="space-y-1 text-xs">
            <span className="block font-medium text-[var(--text-secondary)]">
              {isVi ? "Chọn doanh nghiệp *" : "Select company *"}
            </span>
            <SelectMenu
              ariaLabel={isVi ? "Chọn doanh nghiệp" : "Select company"}
              value={selectedTenantId}
              onChange={(val) => setSelectedTenantId(val)}
              options={activeSelectable.map((t) => ({
                value: t.id,
                label: `${t.displayName} (${t.slug})`
              }))}
            />
          </div>
        )}

        {hasExistingOwner && existingOwner && (
          <div className="rounded-lg border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-3.5 py-2.5 text-xs text-[var(--sem-amber-text)] space-y-1">
            <div className="font-semibold">
              {isVi
                ? `Chủ hiện tại: ${existingOwner.fullName} (${existingOwner.email})`
                : `Current owner: ${existingOwner.fullName} (${existingOwner.email})`}
            </div>
            <div>
              {isUpdatingSameOwner
                ? isVi
                  ? "Đang giữ nguyên email — hệ thống sẽ cập nhật hồ sơ hoặc cấp mật khẩu tạm mới cho chủ hiện tại."
                  : "Keeping the same email updates the current owner or issues a new temporary password."
                : isVi
                  ? "Nhập email mới — hệ thống sẽ tạo tài khoản mới và chuyển quyền Chủ doanh nghiệp sang người mới."
                  : "Entering a new email provisions a new account and transfers Company Owner role."}
            </div>
          </div>
        )}

        <div className="grid gap-3 sm:grid-cols-2">
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-[var(--text-secondary)]">
              {isVi ? "Họ và tên Chủ doanh nghiệp *" : "Company Owner full name *"}
            </span>
            <input
              type="text"
              required
              autoFocus
              data-testid="owner-fullname-input"
              value={fullName}
              onChange={(e) => setFullName(e.target.value)}
              placeholder={isVi ? "Nguyễn Văn An" : "Nguyen Van An"}
              className="wm-input"
            />
          </label>
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-[var(--text-secondary)]">
              {isVi ? "Email đăng nhập *" : "Sign-in email *"}
            </span>
            <input
              type="email"
              required
              data-testid="owner-email-input"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="an.nv@congty.vn"
              className="wm-input"
            />
          </label>
        </div>

        <fieldset className="space-y-2 rounded-lg border border-[var(--border-subtle)] p-3 text-xs">
          <legend className="px-1 font-medium text-[var(--text-secondary)]">
            {isVi ? "Cách kích hoạt đăng nhập" : "Sign-in activation"}
          </legend>
          <label className="flex items-center gap-2 cursor-pointer">
            <input
              type="radio"
              name="company-owner-activation"
              checked={activationMode === "temp"}
              onChange={() => {
                setActivationMode("temp");
                if (!tempPassword) setTempPassword(generateStrongTempPassword());
              }}
            />
            <span className="font-medium text-[var(--text-primary)]">
              {isVi
                ? "Cấp mật khẩu tạm ngay (nhanh nhất — sao chép gửi Zalo/Email)"
                : "Issue temporary password now (fastest — copy & hand off)"}
            </span>
          </label>
          {activationMode === "temp" && (
            <div className="mt-1.5 flex items-center gap-2 pl-5">
              <input
                type="text"
                required
                minLength={12}
                data-testid="owner-temp-password-input"
                value={tempPassword}
                onChange={(e) => setTempPassword(e.target.value)}
                placeholder={isVi ? "Tối thiểu 12 ký tự" : "Min 12 characters"}
                className="wm-input flex-1 font-mono"
              />
              <button
                type="button"
                onClick={() => setTempPassword(generateStrongTempPassword())}
                className="wm-btn-secondary h-9 shrink-0 px-3 text-xs"
              >
                {isVi ? "Tạo mã khác" : "Regenerate"}
              </button>
            </div>
          )}
          <label className="flex items-center gap-2 cursor-pointer pt-1">
            <input
              type="radio"
              name="company-owner-activation"
              checked={activationMode === "email"}
              onChange={() => setActivationMode("email")}
            />
            <span>
              {isVi
                ? "Gửi email kích hoạt cho người dùng tự đặt mật khẩu"
                : "Send activation email so owner sets their own password"}
            </span>
          </label>
        </fieldset>

        <details className="qts-details">
          <summary>
            {isVi ? "Tùy chọn nâng cao (mã nhân sự)" : "Advanced options (employee code)"}
          </summary>
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-[var(--text-secondary)]">
              {isVi ? "Mã nhân sự (tự tạo OWNER-001 nếu để trống)" : "Employee code (auto OWNER-001 if blank)"}
            </span>
            <input
              type="text"
              value={employeeCode}
              onChange={(e) => setEmployeeCode(e.target.value)}
              placeholder="OWNER-001"
              className="wm-input font-mono"
            />
          </label>
        </details>

        <div className="flex justify-end gap-2 pt-2">
          <button
            type="button"
            onClick={onClose}
            className="wm-btn-secondary h-9 px-4 text-xs"
          >
            {isVi ? "Hủy" : "Cancel"}
          </button>
          <button
            type="submit"
            disabled={submitting || !targetUnit}
            data-testid="owner-submit-btn"
            className="wm-btn-primary h-9 px-4 text-xs"
          >
            {submitting
              ? isVi
                ? "Đang lưu..."
                : "Saving..."
              : hasExistingOwner
                ? isUpdatingSameOwner
                  ? isVi
                    ? "Cập nhật chủ doanh nghiệp"
                    : "Update owner"
                  : isVi
                    ? "Chuyển quyền chủ doanh nghiệp"
                    : "Transfer ownership"
                : isVi
                  ? "Cấp tài khoản chủ doanh nghiệp"
                  : "Create Company Owner"}
          </button>
        </div>
      </form>
    </ModalDialog>
  );
}
