import { type FormEvent, useEffect, useState } from "react";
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
  canEditBranding?: boolean;
  onRefresh: () => Promise<void>;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

export function UnitBrandingMfaTab({
  locale,
  overview,
  tenantMeta,
  canEditBranding = true,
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
  const [lastActiveMfaPolicy, setLastActiveMfaPolicy] = useState<Exclude<MfaPolicy, "DISABLED">>(
    initialMfa === "DISABLED" ? "RISK_BASED" : initialMfa
  );
  const [savingMfa, setSavingMfa] = useState(false);

  useEffect(() => {
    setLogoUrl(initialLogo);
    setPrimaryColor(initialColor);
  }, [overview.tenantId, initialLogo, initialColor]);

  useEffect(() => {
    setMfaPolicy(initialMfa);
    if (initialMfa !== "DISABLED") {
      setLastActiveMfaPolicy(initialMfa);
    }
  }, [initialMfa]);

  const mfaEnabled = mfaPolicy !== "DISABLED";

  function handleToggleMfaEnabled() {
    if (mfaEnabled) {
      setLastActiveMfaPolicy(mfaPolicy);
      setMfaPolicy("DISABLED");
    } else {
      setMfaPolicy(lastActiveMfaPolicy);
    }
  }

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
        <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
          {isVi ? "Thương hiệu đăng nhập" : "Sign-In Branding"}
        </h2>

        <form onSubmit={(e) => void handleSaveBranding(e)} className="space-y-4">
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-[var(--text-secondary)]">
              {isVi ? "Link ảnh logo" : "Logo URL"}
            </span>
            <input
              type="text"
              value={logoUrl}
              onChange={(e) => setLogoUrl(e.target.value)}
              placeholder="https://company.vn/logo.png"
              className="wm-input h-9 text-xs"
            />
          </label>

          <div className="space-y-1.5 text-xs">
            <span className="block font-medium text-[var(--text-secondary)]">
              {isVi ? "Màu chủ đạo" : "Primary color"}
            </span>
            <div className="flex flex-wrap items-center gap-2">
              <input
                type="color"
                aria-label={isVi ? "Chọn màu chủ đạo" : "Pick primary color"}
                value={/^#[0-9a-fA-F]{6}$/.test(primaryColor) ? primaryColor : "#1d4ed8"}
                onChange={(e) => setPrimaryColor(e.target.value)}
                className="h-9 w-12 rounded-lg border border-[var(--border-strong)] bg-transparent p-0.5 cursor-pointer"
              />
              <input
                type="text"
                aria-label={isVi ? "Mã màu chủ đạo (Hex)" : "Primary color hex code"}
                value={primaryColor}
                onChange={(e) => setPrimaryColor(e.target.value)}
                className="wm-input h-9 w-32 font-mono text-xs"
              />
              {contrast !== null && !contrastPass && (
                <StatusBadge
                  tone="amber"
                  label={
                    isVi
                      ? "Màu hơi sáng, chữ trắng khó đọc"
                      : `Low contrast (${contrast.toFixed(1)}:1)`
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

          {canEditBranding && (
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
          )}
        </form>
      </section>

      {/* Independent Form 2: MFA / Two-Step Verification ON/OFF Policy */}
      <section className="wm-card p-5 space-y-4">
        <div className="flex items-start justify-between gap-3">
          <div>
            <div className="flex items-center gap-2">
              <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                {isVi ? "Xác thực 2 bước (MFA)" : "Two-Step Verification (MFA)"}
              </h2>
              <StatusBadge
                tone={mfaEnabled ? "green" : "neutral"}
                dot={mfaEnabled}
                label={
                  mfaEnabled
                    ? isVi
                      ? "Đang bật"
                      : "Enabled"
                    : isVi
                      ? "Đang tắt"
                      : "Disabled"
                }
              />
            </div>
            <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)]">
              {isVi
                ? "Bật hoặc tắt yêu cầu xác thực 2 bước cho toàn đơn vị."
                : "Turn two-step verification on or off for this unit."}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={mfaEnabled}
            aria-label={isVi ? "Bật hoặc tắt xác thực 2 bước cho đơn vị" : "Toggle unit MFA"}
            data-testid="unit-mfa-master-toggle"
            disabled={savingMfa}
            onClick={handleToggleMfaEnabled}
            className="apple-switch mt-0.5"
          >
            <span className="apple-switch-thumb" aria-hidden="true" />
          </button>
        </div>

        <form onSubmit={(e) => void handleSaveMfa(e)} className="space-y-3">
          {!mfaEnabled ? (
            <div
              data-testid="unit-mfa-disabled-banner"
              className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3.5 text-xs text-[var(--text-secondary)] leading-relaxed"
            >
              {isVi
                ? "Xác thực 2 bước đang tắt. Nhân sự đăng nhập bằng mật khẩu bình thường; những người muốn bảo mật hơn vẫn có thể tự bật OTP/Passkey trong mục Bảo mật tài khoản."
                : "Two-step verification is turned off. Staff sign in with password only; individuals may still enable OTP or Passkey optionally."}
            </div>
          ) : (
            (
              [
                {
                  value: "RISK_BASED" as Exclude<MfaPolicy, "DISABLED">,
                  title: isVi ? "Theo rủi ro (Khuyến nghị)" : "Risk-based (Recommended)",
                  desc: isVi
                    ? "Bắt buộc với quản trị; nhân viên dùng khi đăng nhập thiết bị lạ."
                    : "Mandatory for admins; prompted for staff on new devices."
                },
                {
                  value: "REQUIRED_ALL" as Exclude<MfaPolicy, "DISABLED">,
                  title: isVi ? "Bắt buộc toàn bộ nhân sự" : "Mandatory for everyone",
                  desc: isVi
                    ? "Mọi tài khoản phải bật Passkey hoặc ứng dụng OTP."
                    : "Everyone must enroll Passkey or OTP."
                },
                {
                  value: "OPTIONAL" as Exclude<MfaPolicy, "DISABLED">,
                  title: isVi ? "Tùy chọn cho nhân viên" : "Optional for employees",
                  desc: isVi
                    ? "Nhân viên tự chọn; quản trị đơn vị vẫn được bảo vệ 2 bước."
                    : "Optional for staff; unit admins remain protected."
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
                  onChange={() => {
                    setMfaPolicy(opt.value);
                    setLastActiveMfaPolicy(opt.value);
                  }}
                  className="mt-0.5"
                />
                <span>
                  <strong className="block text-[var(--text-primary)]">{opt.title}</strong>
                  <span className="mt-0.5 block text-[var(--text-secondary)]">{opt.desc}</span>
                </span>
              </label>
            ))
          )}

          <div className="flex justify-end pt-2">
            <button
              type="submit"
              disabled={savingMfa}
              data-testid="save-unit-mfa-btn"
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
