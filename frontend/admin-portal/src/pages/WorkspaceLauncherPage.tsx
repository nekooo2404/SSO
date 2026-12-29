import { type FormEvent, useState } from "react";
import { ApiError, apiClient } from "../api/client";
import type { AdminMeResponse } from "../api/types";
import type { NavKey } from "../App";
import { QtsBrandMark } from "../components/QtsBrandMark";
import { ModalDialog } from "../components/ModalDialog";
import type { Locale } from "../i18n/messages";
import { isSafeHttpUrl, isSafeLogoUrl } from "../utils/wcag";

interface WorkspaceLauncherPageProps {
  locale: Locale;
  currentUser: AdminMeResponse;
  onNavigate?: (key: NavKey) => void;
}

export function WorkspaceLauncherPage({ locale, currentUser, onNavigate }: WorkspaceLauncherPageProps) {
  const isVi = locale === "vi";
  const apps = currentUser.entitledApps ?? [];
  const [reqModalOpen, setReqModalOpen] = useState(false);
  const [reqProduct, setReqProduct] = useState(apps[0]?.productCode ?? "qsystem");
  const [reqModule, setReqModule] = useState("");
  const [reqReason, setReqReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function handleSubmitAccessRequest(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await apiClient.submitWorkspaceAccessRequest({
        productCode: reqProduct.trim(),
        moduleCode: reqModule.trim() || undefined,
        reason: reqReason.trim() || undefined
      });
      setReqModalOpen(false);
      setReqModule("");
      setReqReason("");
      setNotice(
        isVi
          ? "Đã gửi yêu cầu mở quyền tới quản trị viên doanh nghiệp."
          : "Access request submitted to your company administrator."
      );
    } catch (err) {
      setError(err instanceof ApiError ? err.message : String(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section data-testid="workspace-launcher-page" className="wm-enter space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div className="flex items-center gap-3 min-w-0">
          {/* QTS-First Co-branding Lockup: QTS logo is always anchored first */}
          <div className="flex shrink-0 items-center gap-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-card)] px-2.5 py-1.5">
            <QtsBrandMark size={30} />
            {isSafeLogoUrl(currentUser.logoUrl) && (
              <>
                <span className="text-xs font-medium text-[var(--text-muted)]" aria-hidden="true">×</span>
                <img
                  src={currentUser.logoUrl!.trim()}
                  alt={currentUser.tenantDisplayName ?? "Enterprise logo"}
                  className="h-7 w-7 rounded-md object-contain bg-white p-0.5"
                />
              </>
            )}
          </div>
          <div className="min-w-0">
            <h1 className="m-0 text-[clamp(1.375rem,1.1rem+1.1vw,1.75rem)] font-semibold tracking-tight text-[var(--text-primary)]">
              {currentUser.tenantDisplayName
                ? `${currentUser.tenantDisplayName} — ${isVi ? "Không gian làm việc" : "Workspace Hub"}`
                : isVi
                  ? "Không gian ứng dụng của bạn"
                  : "Your Workspace Hub"}
            </h1>
            <p className="mt-1 mb-0 text-sm text-[var(--text-secondary)]">
              {isVi
                ? "Mở nhanh 1 chạm vào các phần mềm được cấp phép · Protected by QTS Identity."
                : "One-click launch into every entitled software workspace · Protected by QTS Identity."}
            </p>
          </div>
        </div>
        <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto">
          {(onNavigate || isSafeHttpUrl(currentUser.accountConsoleUrl)) && (
            <a
              href={isSafeHttpUrl(currentUser.accountConsoleUrl) ? currentUser.accountConsoleUrl!.trim() : "#/security"}
              target={onNavigate ? undefined : "_blank"}
              rel={onNavigate ? undefined : "noopener noreferrer"}
              data-testid="self-service-security-link"
              onClick={(e) => {
                if (onNavigate) {
                  e.preventDefault();
                  onNavigate("security");
                }
              }}
              className="wm-btn-secondary min-h-[44px] sm:min-h-[38px] flex-1 sm:flex-none px-3.5 text-xs no-underline"
            >
              {isVi ? "Passkey, MFA & Phiên của tôi" : "My Passkey, MFA & Sessions"}
            </a>
          )}
          {currentUser.tenantSlug && (
            <button
              type="button"
              data-testid="open-access-request-btn"
              onClick={() => setReqModalOpen(true)}
              className="wm-btn-primary min-h-[44px] sm:min-h-[38px] flex-1 sm:flex-none px-3.5 text-xs"
            >
              {isVi ? "Yêu cầu mở thêm quyền" : "Request Access"}
            </button>
          )}
        </div>
      </div>

      {notice && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {notice}
        </div>
      )}
      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}

      {apps.length === 0 ? (
        <div className="wm-card p-8 text-center space-y-3">
          <p className="m-0 text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Tài khoản của bạn chưa được cấp quyền truy cập phần mềm nào."
              : "Your account has not been granted access to any software yet."}
          </p>
          {currentUser.tenantSlug && (
            <button
              type="button"
              onClick={() => setReqModalOpen(true)}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {isVi ? "Gửi yêu cầu tới Chủ doanh nghiệp" : "Request access from Company Owner"}
            </button>
          )}
        </div>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {apps.map((app) => (
            <article
              key={app.productCode}
              data-testid={`launcher-card-${app.productCode}`}
              className="wm-card p-5 flex flex-col justify-between gap-4"
            >
              <div className="space-y-2">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                      {app.displayName}
                    </h2>
                    <span className="font-mono text-xs text-[var(--text-muted)]">
                      {app.productCode}
                    </span>
                  </div>
                  <span
                    className={
                      app.appAdmin ? "wm-pill wm-pill-blue shrink-0" : "wm-pill wm-pill-green shrink-0"
                    }
                  >
                    {app.appAdmin ? "App Admin" : app.appRole}
                  </span>
                </div>
                <div className="flex flex-wrap gap-1.5 pt-1">
                  {app.effectiveModules.map((mod) => (
                    <span
                      key={mod}
                      className="rounded-md border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-2 py-0.5 font-mono text-[11px] text-[var(--text-secondary)]"
                    >
                      {mod}
                    </span>
                  ))}
                </div>
              </div>

              <div>
                {isSafeHttpUrl(app.launchUrl) ? (
                  <a
                    href={app.launchUrl!.trim()}
                    target="_blank"
                    rel="noopener noreferrer"
                    data-testid={`launch-app-${app.productCode}`}
                    className="wm-btn-primary min-h-[44px] w-full text-sm font-medium no-underline"
                  >
                    {isVi ? "Mở ứng dụng →" : "Launch app →"}
                  </a>
                ) : (
                  <span className="block text-xs text-[var(--text-muted)]">
                    {isVi ? "Đang chờ cấu hình tên miền ứng dụng" : "App domain pending configuration"}
                  </span>
                )}
              </div>
            </article>
          ))}
        </div>
      )}

      <ModalDialog
        open={reqModalOpen}
        title={isVi ? "Gửi yêu cầu mở quyền phần mềm" : "Request Software Access"}
        testId="workspace-access-request-modal"
        onClose={() => setReqModalOpen(false)}
      >
        <form onSubmit={(e) => void handleSubmitAccessRequest(e)} className="space-y-4">
          <div>
            <label htmlFor="req-product" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {isVi ? "Mã phần mềm" : "Software code"}
            </label>
            <input
              id="req-product"
              type="text"
              required
              value={reqProduct}
              onChange={(e) => setReqProduct(e.target.value)}
              placeholder="qsystem"
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div>
            <label htmlFor="req-module" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {isVi ? "Module cần mở (VD: qcrm, qtask, qhrm)" : "Module (e.g. qcrm, qtask, qhrm)"}
            </label>
            <input
              id="req-module"
              type="text"
              value={reqModule}
              onChange={(e) => setReqModule(e.target.value)}
              placeholder="qcrm"
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div>
            <label htmlFor="req-reason" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {isVi ? "Lý do công việc" : "Business reason"}
            </label>
            <textarea
              id="req-reason"
              rows={3}
              value={reqReason}
              onChange={(e) => setReqReason(e.target.value)}
              className="wm-input w-full p-3 text-sm"
            />
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setReqModalOpen(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {isVi ? "Hủy" : "Cancel"}
            </button>
            <button type="submit" disabled={busy} className="wm-btn-primary h-9 px-4 text-xs">
              {isVi ? "Gửi yêu cầu" : "Submit"}
            </button>
          </div>
        </form>
      </ModalDialog>
    </section>
  );
}
