import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { DashboardSummaryResponse } from "../api/types";
import {
  AlertMarkIcon,
  ArrowRightIcon,
  RefreshArrowsIcon,
  ShieldMarkIcon
} from "../components/Icons";
import { StatusBadge } from "../components/ui/StatusBadge";
import { formatVietnamDateTime, formatVietnamTime } from "../domain/audit";
import { messages, type Locale } from "../i18n/messages";

interface DashboardPageProps {
  locale: Locale;
  onNavigate?: (key: string) => void;
}

export function DashboardPage({ locale, onNavigate }: DashboardPageProps) {
  const isVi = locale === "vi";
  const m = messages[locale];
  const [summary, setSummary] = useState<DashboardSummaryResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await apiClient.getDashboardSummary();
      setSummary(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load dashboard");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const forMe = summary?.pendingApprovalsForMe ?? summary?.pendingApprovals ?? 0;
  const submittedByMe = summary?.pendingApprovalsSubmittedByMe ?? 0;
  const syncErrors = (summary?.failedOutboxEvents ?? 0) + (summary?.dlqDeliveries ?? 0);
  const updatedLabel = formatVietnamTime(summary?.checkedAt ?? new Date().toISOString());

  return (
    <div className="wm-enter space-y-5 sm:space-y-6">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-[1.75rem]">
            {m.dashboard.title}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? `Cập nhật lúc ${updatedLabel} (UTC+7) · Theo dõi nhanh công việc cần duyệt, đơn vị và đồng bộ ứng dụng.`
              : `Updated at ${updatedLabel} (UTC+7) · Review pending approvals, units, and application sync.`}
          </p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="wm-btn-secondary shrink-0 px-3 text-xs sm:text-sm"
        >
          <RefreshArrowsIcon
            className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
          />
          <span className="hidden sm:inline">{m.common.refresh}</span>
        </button>
      </div>

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}

      {loading && !summary ? (
        <div className="space-y-4" aria-label={m.common.loading}>
          <div className="wm-skeleton h-20 w-full" />
          <div className="wm-skeleton h-28 w-full" />
        </div>
      ) : summary ? (
        <div className="space-y-6">
          {/* Top priority block: Actionable work split clearly by role */}
          <section
            aria-label={isVi ? "Công việc của bạn" : "Your work"}
            className={`ws-status-strip ${
              forMe > 0 || syncErrors > 0 ? "ws-status-strip-warning" : ""
            }`}
          >
            <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
              <div className="space-y-2">
                <div className="flex flex-wrap items-center gap-2">
                  {(forMe > 0 || syncErrors > 0) && (
                    <AlertMarkIcon className="h-4 w-4 shrink-0" />
                  )}
                  <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                    {isVi ? "Công việc của bạn" : "Your work"}
                  </h2>
                  {summary.oldestPendingApprovalAt && (forMe > 0 || submittedByMe > 0) && (
                    <span className="text-xs text-[var(--text-secondary)] tabular-nums">
                      · {isVi ? "Yêu cầu lâu nhất từ" : "Oldest since"}{" "}
                      {formatVietnamDateTime(summary.oldestPendingApprovalAt)}
                    </span>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-x-6 gap-y-1.5 text-xs tabular-nums">
                  <span>
                    {isVi ? "Cần tôi duyệt" : "Needs my review"}:{" "}
                    <strong className="font-semibold text-[var(--text-primary)]">{forMe}</strong>
                  </span>
                  <span>
                    {isVi ? "Tôi đã gửi" : "Submitted by me"}:{" "}
                    <strong className="font-semibold text-[var(--text-primary)]">
                      {submittedByMe}
                    </strong>
                  </span>
                  <span>
                    {isVi ? "Sự kiện đồng bộ lỗi" : "Failed sync events"}:{" "}
                    <strong className="font-semibold text-[var(--text-primary)]">
                      {summary.failedOutboxEvents}
                    </strong>
                  </span>
                  <span>
                    {isVi ? "Gói gửi ứng dụng cần xử lý lại" : "Deliveries needing retry"}:{" "}
                    <strong className="font-semibold text-[var(--text-primary)]">
                      {summary.dlqDeliveries}
                    </strong>
                  </span>
                </div>
              </div>

              {onNavigate && (
                <div className="flex flex-wrap items-center gap-2 shrink-0">
                  {(forMe > 0 || submittedByMe > 0) && (
                    <button
                      type="button"
                      data-testid="dashboard-goto-approvals"
                      onClick={() => onNavigate("approvals")}
                      className={
                        forMe > 0
                          ? "wm-btn-primary h-9 px-3.5 text-xs"
                          : "wm-btn-secondary h-9 px-3.5 text-xs"
                      }
                    >
                      {forMe > 0
                        ? isVi
                          ? `Duyệt ${forMe} yêu cầu`
                          : `Review ${forMe} request(s)`
                        : isVi
                          ? `Theo dõi ${submittedByMe} yêu cầu đã gửi`
                          : `Track ${submittedByMe} submitted`}
                      <ArrowRightIcon className="h-3.5 w-3.5" />
                    </button>
                  )}
                  {syncErrors > 0 && (
                    <button
                      type="button"
                      data-testid="dashboard-goto-sync"
                      onClick={() => onNavigate("sync")}
                      className="wm-btn-secondary h-9 px-3.5 text-xs"
                    >
                      {isVi ? "Mở Đồng bộ" : "Open Sync"}
                      <ArrowRightIcon className="h-3.5 w-3.5" />
                    </button>
                  )}
                </div>
              )}
            </div>
          </section>

          {/* Clickable 4-column KPI bento ledger */}
          <section className="ws-ledger grid grid-cols-2 lg:grid-cols-4">
            <button
              type="button"
              onClick={() => onNavigate?.("tenants")}
              className="group w-full border-0 border-r border-b border-[var(--border-subtle)] bg-transparent p-4 sm:p-5 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer lg:border-b-0"
            >
              <div className="flex items-center justify-between text-xs font-medium text-[var(--text-secondary)]">
                <span>{m.dashboard.tenantsCard}</span>
                <ArrowRightIcon className="h-3.5 w-3.5 opacity-50 group-hover:opacity-100" />
              </div>
              <div className="mt-2 text-[1.75rem] sm:text-[2rem] font-semibold leading-none tracking-tight text-[var(--text-primary)] tabular-nums">
                {summary.totalTenants}
              </div>
              <p className="mt-2 mb-0 text-xs text-[var(--text-muted)] tabular-nums">
                {m.dashboard.activeLabel}:{" "}
                <span className="font-medium text-[var(--sem-green-text)]">
                  {summary.activeTenants}
                </span>
              </p>
            </button>

            <button
              type="button"
              onClick={() => onNavigate?.("apps")}
              className="group w-full border-0 border-b border-[var(--border-subtle)] bg-transparent p-4 sm:p-5 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer lg:border-r lg:border-b-0"
            >
              <div className="flex items-center justify-between text-xs font-medium text-[var(--text-secondary)]">
                <span>{m.dashboard.appsCard}</span>
                <ArrowRightIcon className="h-3.5 w-3.5 opacity-50 group-hover:opacity-100" />
              </div>
              <div className="mt-2 text-[1.75rem] sm:text-[2rem] font-semibold leading-none tracking-tight text-[var(--text-primary)] tabular-nums">
                {summary.totalApps}
              </div>
              <p className="mt-2 mb-0 text-xs text-[var(--text-muted)] tabular-nums">
                {m.dashboard.activeLabel}:{" "}
                <span className="font-medium text-[var(--sem-green-text)]">
                  {summary.activeApps}
                </span>
              </p>
            </button>

            <button
              type="button"
              onClick={() => onNavigate?.("approvals")}
              className="group w-full border-0 border-r border-[var(--border-subtle)] bg-transparent p-4 sm:p-5 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer"
            >
              <div className="flex items-center justify-between text-xs font-medium text-[var(--text-secondary)]">
                <span>{isVi ? "Cần tôi duyệt" : "Awaiting my review"}</span>
                <ArrowRightIcon className="h-3.5 w-3.5 opacity-50 group-hover:opacity-100" />
              </div>
              <div className="mt-2 text-[1.75rem] sm:text-[2rem] font-semibold leading-none tracking-tight text-[var(--text-primary)] tabular-nums">
                {forMe}
              </div>
              <p className="mt-2 mb-0 text-xs text-[var(--text-muted)] tabular-nums">
                {isVi ? `Tôi đã gửi: ${submittedByMe}` : `Submitted by me: ${submittedByMe}`}
              </p>
            </button>

            <button
              type="button"
              onClick={() => onNavigate?.("sync")}
              className="group w-full border-0 bg-transparent p-4 sm:p-5 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer"
            >
              <div className="flex items-center justify-between text-xs font-medium text-[var(--text-secondary)]">
                <span>{isVi ? "Đồng bộ ứng dụng" : "App deliveries"}</span>
                <ArrowRightIcon className="h-3.5 w-3.5 opacity-50 group-hover:opacity-100" />
              </div>
              <div className="mt-2 text-[1.75rem] sm:text-[2rem] font-semibold leading-none tracking-tight text-[var(--text-primary)] tabular-nums">
                {summary.pendingDeliveries}
              </div>
              <p
                className={`mt-2 mb-0 text-xs tabular-nums ${
                  summary.dlqDeliveries > 0
                    ? "font-medium text-[var(--sem-red-text)]"
                    : "text-[var(--text-muted)]"
                }`}
              >
                {isVi
                  ? `Cần xử lý lại: ${summary.dlqDeliveries}`
                  : `Needs retry: ${summary.dlqDeliveries}`}
              </p>
            </button>
          </section>

          {/* Compact Security Health bar + auto-collapsed completed checklist */}
          {(() => {
            const score = summary.securityHealthScore ?? 100;
            const mfaCount = summary.mfaEnforcedTenants ?? summary.activeTenants;
            const brandedCount = summary.brandedTenants ?? 0;
            const checklist = [
              {
                id: "tenant",
                done: summary.activeTenants > 0,
                label: isVi ? "1. Khởi tạo đơn vị hoạt động" : "1. Provision an active unit",
                nav: "tenants"
              },
              {
                id: "mfa",
                done: summary.totalTenants === 0 || mfaCount >= summary.totalTenants,
                label: isVi ? "2. Bật chính sách MFA cho đơn vị" : "2. Enforce unit MFA policy",
                nav: "tenants"
              },
              {
                id: "apps",
                done: summary.activeApps > 0,
                label: isVi ? "3. Kết nối ứng dụng & kiểm tra trạng thái" : "3. Connect apps & verify",
                nav: "apps"
              }
            ];
            const completedSteps = checklist.filter((c) => c.done).length;
            return (
              <section
                data-testid="dashboard-security-health"
                className="wm-card p-4 sm:p-5 space-y-3"
              >
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div className="flex items-center gap-3 min-w-0">
                    <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-[var(--accent-soft-bg)] text-[var(--accent-primary)]">
                      <ShieldMarkIcon className="h-4 w-4" />
                    </div>
                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-sm font-semibold text-[var(--text-primary)] tabular-nums">
                          {isVi ? "Điểm an toàn:" : "Security health:"} {score}/100
                        </span>
                        <StatusBadge
                          tone={score >= 85 ? "green" : "amber"}
                          label={
                            score >= 85
                              ? isVi
                                ? "Đạt chuẩn vận hành"
                                : "Healthy"
                              : isVi
                                ? "Cần tối ưu thêm"
                                : "Action recommended"
                          }
                        />
                      </div>
                      <p className="mt-0.5 mb-0 text-xs text-[var(--text-secondary)] tabular-nums">
                        {isVi
                          ? brandedCount > 0
                            ? `MFA bật ở ${mfaCount}/${summary.totalTenants} đơn vị · ${brandedCount}/${summary.totalTenants} đơn vị có giao diện riêng`
                            : `MFA bật ở ${mfaCount}/${summary.totalTenants} đơn vị · Dùng giao diện chuẩn QTS`
                          : `MFA enforced on ${mfaCount}/${summary.totalTenants} units`}
                      </p>
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <a
                      href="/trust"
                      data-testid="dashboard-trust-link"
                      className="wm-btn-secondary h-8 px-3 text-xs no-underline"
                    >
                      {isVi ? "Trạng thái dịch vụ" : "Service Status"}
                    </a>
                    {onNavigate && (
                      <button
                        type="button"
                        onClick={() => onNavigate("audit")}
                        className="wm-btn-secondary h-8 px-3 text-xs"
                      >
                        {isVi ? "Nhật ký hoạt động" : "Activity Log"}
                      </button>
                    )}
                  </div>
                </div>

                <details className="qts-details" open={completedSteps < checklist.length}>
                  <summary>
                    <span>
                      {isVi
                        ? `Thiết lập ban đầu (${completedSteps}/${checklist.length} hoàn tất)`
                        : `Initial setup (${completedSteps}/${checklist.length} complete)`}
                    </span>
                  </summary>
                  <div className="grid gap-2 sm:grid-cols-3">
                    {checklist.map((item) => (
                      <button
                        key={item.id}
                        type="button"
                        onClick={() => onNavigate?.(item.nav)}
                        className="flex items-center justify-between gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-card)] px-3 py-2 text-left text-xs transition-colors hover:bg-[var(--surface-hover)] cursor-pointer"
                      >
                        <span
                          className={
                            item.done
                              ? "font-medium text-[var(--sem-green-text)]"
                              : "font-medium text-[var(--text-primary)]"
                          }
                        >
                          {item.done ? "✓ " : "○ "}
                          {item.label}
                        </span>
                        <ArrowRightIcon className="h-3.5 w-3.5 shrink-0 text-[var(--text-muted)]" />
                      </button>
                    ))}
                  </div>
                </details>
              </section>
            );
          })()}
        </div>
      ) : null}
    </div>
  );
}
