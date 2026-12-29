import { type FormEvent, useState } from "react";
import { apiClient } from "../../api/client";
import type {
  MfaPolicy,
  TenantGovernanceOverview,
  TenantResponse
} from "../../api/types";
import { QtsBrandMark } from "../../components/QtsBrandMark";
import { StatusBadge } from "../../components/ui/StatusBadge";
import type { Locale } from "../../i18n/messages";
import { hexContrastOnWhite, isSafeLogoUrl } from "../../utils/wcag";

interface UnitBrandingMfaTabProps {
  locale: Locale;
  overview: TenantGovernanceOverview;
  tenantMeta: TenantResponse | null;
  onRefresh: () => Promise<void>;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

export function UnitBrandingMfaTab({
  locale,
  overview,
  tenantMeta,
  onRefresh,
  onNotice,
  onError
}: UnitBrandingMfaTabProps) {
  const isVi = locale === "vi";
  const initialLogo = tenantMeta?.logoUrl ?? overview.commercial?.logoUrl ?? "";
  const initialColor = tenantMeta?.primaryColor ?? overview.commercial?.primaryColor ?? "#1d4ed8";
  const initialMfa: MfaPolicy =
    tenantMeta?.mfaPolicy ?? overview.commercial?.mfaPolicy ?? "RISK_BASED";

  const [logoUrl, setLogoUrl] = useState(initialLogo);
  const [primaryColor, setPrimaryColor] = useState(initialColor);
  const [savingBrand, setSavingBrand] = useState(false);

  const [mfaPolicy, setMfaPolicy] = useState<MfaPolicy>(initialMfa);
  const [savingMfa, setSavingMfa] = useState(false);

  const contrast = hexContrastOnWhite(primaryColor);
  const contrastPass = contrast !== null && contrast >= 4.5;

  async function handleSaveBranding(e: FormEvent) {
    e.preventDefault();
    setSavingBrand(true);
    onError(null);
    onNotice(null);
    try {
      await apiClient.updateTenantBranding(overview.tenantId, {
        logoUrl: logoUrl.trim() || null,
        primaryColor: primaryColor.trim() || null
      });
      onNotice(isVi ? "Đã lưu nhận diện thương hiệu cho đơn vị." : "Unit branding updated.");
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Failed to save branding");
    } finally {
      setSavingBrand(false);
    }
  }

  async function handleSaveMfa(e: FormEvent) {
    e.preventDefault();
    setSavingMfa(true);
    onError(null);
    onNotice(null);
    try {
      await apiClient.updateTenantMfaPolicy(overview.tenantId, mfaPolicy);
      onNotice(isVi ? "Đã cập nhật chính sách xác thực 2 lớp (MFA)." : "MFA policy updated.");
      await onRefresh();
    } catch (err) {
      onError(err instanceof Error ? err.message : "Failed to save MFA policy");
    } finally {
      setSavingMfa(false);
    }
  }

  return (
    <div className="grid gap-5 lg:grid-cols-2">
      {/* Independent Form 1: Visual Branding */}
      <section className="wm-card p-5 space-y-4">
        <div>
          <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
            {isVi ? "Nhận diện thương hiệu đăng nhập" : "Sign-In Co-Branding"}
          </h2>
          <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)]">
            {isVi
              ? "Thay đổi logo và màu nút chính hiển thị trên trang đăng nhập riêng của đơn vị. Không ảnh hưởng chính sách bảo mật."
              : "Customize logo and primary button color on the unit sign-in screen without affecting MFA policy."}
          </p>
        </div>

        <form onSubmit={(e) => void handleSaveBranding(e)} className="space-y-4">
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-[var(--text-secondary)]">
              {isVi ? "Đường dẫn logo (HTTPS)" : "Logo URL (HTTPS)"}
            </span>
            <input
              type="url"
              value={logoUrl}
              onChange={(e) => setLogoUrl(e.target.value)}
              placeholder="https://company.vn/logo.png"
              className="wm-input h-9 text-xs"
            />
          </label>

          <div className="space-y-1.5 text-xs">
            <span className="block font-medium text-[var(--text-secondary)]">
              {isVi ? "Màu nút chính (HEX)" : "Primary button color (HEX)"}
            </span>
            <div className="flex flex-wrap items-center gap-2">
              <input
                type="color"
                value={/^#[0-9a-fA-F]{6}$/.test(primaryColor) ? primaryColor : "#1d4ed8"}
                onChange={(e) => setPrimaryColor(e.target.value)}
                className="h-9 w-12 rounded-lg border border-[var(--border-strong)] bg-transparent p-0.5 cursor-pointer"
              />
              <input
                type="text"
                value={primaryColor}
                onChange={(e) => setPrimaryColor(e.target.value)}
                className="wm-input h-9 w-32 font-mono text-xs"
              />
              {contrast !== null && (
                <StatusBadge
                  tone={contrastPass ? "green" : "amber"}
                  label={
                    isVi
                      ? `Chữ trắng trên ${primaryColor}: ${contrast.toFixed(1)}:1`
                      : `White text on ${primaryColor}: ${contrast.toFixed(1)}:1`
                  }
                />
              )}
            </div>
          </div>

          {/* Live Preview */}
          <div className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-4 flex items-center justify-between gap-3">
            <div className="flex items-center gap-2.5 min-w-0">
              {isSafeLogoUrl(logoUrl) ? (
                <img
                  src={logoUrl}
                  alt={overview.tenantDisplayName}
                  className="h-8 w-8 rounded-lg object-contain bg-white p-0.5"
                />
              ) : (
                <QtsBrandMark size={32} />
              )}
              <div className="min-w-0">
                <div className="truncate text-xs font-semibold text-[var(--text-primary)]">
                  {overview.tenantDisplayName}
                </div>
                <div className="text-[11px] text-[var(--text-muted)]">
                  {isVi ? "Xem trước nút đăng nhập" : "Sign-in button preview"}
                </div>
              </div>
            </div>
            <span
              className="rounded-lg px-3 py-1.5 text-xs font-medium text-white shrink-0"
              style={{
                backgroundColor: /^#[0-9a-fA-F]{6}$/.test(primaryColor) ? primaryColor : "#1d4ed8"
              }}
            >
              {isVi ? "Đăng nhập" : "Sign in"}
            </span>
          </div>

          <div className="flex justify-end">
            <button
              type="submit"
              disabled={savingBrand}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {savingBrand
                ? isVi
                  ? "Đang lưu..."
                  : "Saving..."
                : isVi
                  ? "Lưu thương hiệu"
                  : "Save branding"}
            </button>
          </div>
        </form>
      </section>

      {/* Independent Form 2: MFA Security Policy (no raw "LoA 2", clear impact description per A17) */}
      <section className="wm-card p-5 space-y-4">
        <div>
          <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
            {isVi ? "Chính sách xác thực 2 lớp (MFA)" : "Multi-Factor Authentication Policy"}
          </h2>
          <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)]">
            {isVi
              ? "Thay đổi mức xác thực là thao tác nhạy cảm và sẽ yêu cầu bạn xác nhận lại bằng Passkey hoặc mã OTP trước khi áp dụng."
              : "Changing MFA policy requires recent Passkey or authenticator verification."}
          </p>
        </div>

        <form onSubmit={(e) => void handleSaveMfa(e)} className="space-y-3">
          {(
            [
              {
                value: "RISK_BASED" as MfaPolicy,
                title: isVi ? "Theo rủi ro (Khuyến nghị)" : "Risk-based (Recommended)",
                desc: isVi
                  ? "Bắt buộc Passkey/OTP với Quản trị viên & Chủ doanh nghiệp; nhân viên thường dùng khi đăng nhập từ thiết bị lạ."
                  : "Mandatory for admins and company owners; prompted for employees on new devices."
              },
              {
                value: "REQUIRED_ALL" as MfaPolicy,
                title: isVi ? "Bắt buộc toàn bộ nhân sự" : "Mandatory for everyone",
                desc: isVi
                  ? "100% tài khoản thuộc đơn vị phải thiết lập Passkey hoặc ứng dụng OTP ở lần đăng nhập kế tiếp."
                  : "Every user in this unit must enroll Passkey or OTP on next sign-in."
              },
              {
                value: "OPTIONAL" as MfaPolicy,
                title: isVi ? "Tùy chọn cho nhân viên" : "Optional for employees",
                desc: isVi
                  ? "Nhân viên tự chọn bật MFA; riêng tài khoản quản trị vẫn luôn bắt buộc xác thực 2 lớp."
                  : "Optional for regular staff; privileged admins remain protected by MFA."
              }
            ] as const
          ).map((opt) => (
            <label
              key={opt.value}
              className={`flex items-start gap-2.5 rounded-xl border p-3 text-xs cursor-pointer transition-colors ${
                mfaPolicy === opt.value
                  ? "border-[var(--accent-primary)] bg-[var(--accent-soft-bg)]"
                  : "border-[var(--border-subtle)] hover:bg-[var(--surface-hover)]"
              }`}
            >
              <input
                type="radio"
                name="unit-mfa-policy"
                checked={mfaPolicy === opt.value}
                onChange={() => setMfaPolicy(opt.value)}
                className="mt-0.5"
              />
              <span>
                <strong className="block text-[var(--text-primary)]">{opt.title}</strong>
                <span className="mt-0.5 block text-[var(--text-secondary)]">{opt.desc}</span>
              </span>
            </label>
          ))}

          <div className="flex justify-end pt-2">
            <button
              type="submit"
              disabled={savingMfa}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {savingMfa
                ? isVi
                  ? "Đang áp dụng..."
                  : "Applying..."
                : isVi
                  ? "Lưu chính sách MFA"
                  : "Save MFA policy"}
            </button>
          </div>
        </form>
      </section>
    </div>
  );
}
