import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { DashboardSummaryResponse } from "../api/types";
import type { NavKey } from "../App";
import {
  AlertMarkIcon,
  ArrowRightIcon,
  RefreshArrowsIcon,
  ShieldMarkIcon
} from "../components/Icons";
import { messages, type Locale } from "../i18n/messages";

interface DashboardPageProps {
  locale: Locale;
  onNavigate?: (key: NavKey) => void;
}

export function DashboardPage({ locale, onNavigate }: DashboardPageProps) {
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

  const hasUrgentQueue =
    summary !== null &&
    (summary.pendingApprovals > 0 || summary.failedOutboxEvents > 0 || summary.dlqDeliveries > 0);

  return (
    <div className="wm-enter space-y-5 sm:space-y-8">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-[1.75rem]">
            {m.dashboard.title}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">{m.dashboard.subtitle}</p>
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
          <div className="wm-skeleton h-16 w-full" />
          <div className="wm-skeleton h-28 w-full" />
        </div>
      ) : summary ? (
        <div className="space-y-6 sm:space-y-8">
          {/* Actionable Executive Security Health Score Card */}
          {(() => {
            const score = summary.securityHealthScore ?? 100;
            const isVi = locale === "vi";
            const mfaCount = summary.mfaEnforcedTenants ?? summary.activeTenants;
            const brandedCount = summary.brandedTenants ?? 0;
            const checklist = [
              {
                id: "tenant",
                done: summary.activeTenants > 0,
                label: isVi ? "1. Khởi tạo doanh nghiệp hoạt động" : "1. Provision an active enterprise",
                nav: "tenants" as NavKey
              },
              {
                id: "mfa",
                done: summary.totalTenants === 0 || mfaCount >= summary.totalTenants,
                label: isVi
                  ? "2. Bật chính sách MFA & nhận diện QTS Co-brand"
                  : "2. Enable MFA policy & QTS Co-branding",
                nav: "governance" as NavKey
              },
              {
                id: "apps",
                done: summary.activeApps > 0,
                label: isVi ? "3. Kết nối ứng dụng & kiểm tra Trust Center" : "3. Connect apps & verify Trust Center",
                nav: "apps" as NavKey
              }
            ];
            const completedSteps = checklist.filter((c) => c.done).length;
            return (
              <section
                data-testid="dashboard-security-health"
                className="wm-card p-4 sm:p-6 space-y-4"
              >
                <div className="flex flex-wrap items-start justify-between gap-4">
                  <div className="flex items-start gap-3">
                    <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-[var(--accent-soft-bg)] text-[var(--accent-primary)]">
                      <ShieldMarkIcon className="h-5 w-5" />
                    </div>
                    <div>
                      <div className="text-xs font-medium text-[var(--text-secondary)]">
                        {isVi ? "Điểm An toàn Hệ thống" : "Platform Security Health Score"}
                      </div>
                      <div className="mt-0.5 flex flex-wrap items-baseline gap-2">
                        <span className="text-2xl font-semibold text-[var(--text-primary)] tabular-nums">
                          {score}/100
                        </span>
                        <span className={score >= 85 ? "wm-pill wm-pill-green" : "wm-pill wm-pill-amber"}>
                          {score >= 85
                            ? isVi
                              ? "Chuẩn Enterprise"
                              : "Enterprise Ready"
                            : isVi
                              ? "Cần tối ưu thêm"
                              : "Action Recommended"}
                        </span>
                      </div>
                      <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)] tabular-nums">
                        {isVi
                          ? `MFA bảo vệ ${mfaCount}/${summary.totalTenants} đơn vị · ${brandedCount} đơn vị đã gắn nhận diện QTS Co-brand`
                          : `MFA active on ${mfaCount}/${summary.totalTenants} tenants · ${brandedCount} co-branded`}
                      </p>
                    </div>
                  </div>
                  <div className="flex w-full flex-wrap gap-2 sm:w-auto">
                    {onNavigate && (
                      <button
                        type="button"
                        onClick={() => onNavigate("security")}
                        className="wm-btn-secondary min-h-[40px] flex-1 sm:flex-none px-3 text-xs"
                      >
                        {isVi ? "Bảo mật cá nhân" : "My Security"}
                      </button>
                    )}
                    <a
                      href="/trust"
                      data-testid="dashboard-trust-link"
                      className="wm-btn-secondary min-h-[40px] flex-1 sm:flex-none px-3 text-xs no-underline"
                    >
                      {isVi ? "Trang Tin cậy (/trust)" : "Public Trust Center"}
                    </a>
                  </div>
                </div>

                <div
                  className="h-2 w-full overflow-hidden rounded-full bg-[var(--surface-inset)]"
                  role="progressbar"
                  aria-valuenow={score}
                  aria-valuemin={0}
                  aria-valuemax={100}
                >
                  <div
                    className="h-full rounded-full transition-all duration-300"
                    style={{
                      width: `${score}%`,
                      backgroundColor: score >= 85 ? "var(--sem-green-dot)" : "var(--sem-amber-dot)"
                    }}
                  />
                </div>

                {/* 3-Minute Setup Checklist */}
                <details className="qts-details" open={completedSteps < checklist.length}>
                  <summary>
                    <span>
                      {isVi
                        ? `Thiết lập nhanh trong 3 phút (${completedSteps}/${checklist.length} hoàn tất)`
                        : `3-Minute Enterprise Setup (${completedSteps}/${checklist.length} complete)`}
                    </span>
                  </summary>
                  <div className="grid gap-2 sm:grid-cols-3">
                    {checklist.map((item) => (
                      <button
                        key={item.id}
                        type="button"
                        onClick={() => onNavigate?.(item.nav)}
                        className="flex items-center justify-between gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-card)] px-3 py-2.5 text-left text-xs transition-colors hover:bg-[var(--surface-hover)] cursor-pointer"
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

          {/* Show status strip only when there is a pending approval or sync error */}
          {hasUrgentQueue && (
            <section
              aria-label={m.dashboard.attentionHeading}
              className="ws-status-strip ws-status-strip-warning"
            >
              <div className="flex flex-wrap items-center justify-between gap-4">
                <div className="flex items-start gap-3">
                  <AlertMarkIcon className="mt-0.5 h-5 w-5 shrink-0" />
                  <div>
                    <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                      {m.dashboard.attentionHeading}
                    </h2>
                    <div className="mt-1.5 flex flex-wrap items-baseline gap-x-5 gap-y-1 text-xs tabular-nums">
                      <span>
                        {m.dashboard.pendingApprovalsCard}:{" "}
                        <strong className="font-semibold">{summary.pendingApprovals}</strong>
                      </span>
                      <span>
                        {m.dashboard.failedShort}:{" "}
                        <strong className="font-semibold">{summary.failedOutboxEvents}</strong>
                      </span>
                      <span>
                        {m.dashboard.dlqShort}:{" "}
                        <strong className="font-semibold">{summary.dlqDeliveries}</strong>
                      </span>
                    </div>
                  </div>
                </div>

                {onNavigate && (
                  <div className="flex w-full flex-col gap-2 sm:w-auto sm:flex-row sm:flex-wrap sm:items-center">
                    {summary.pendingApprovals > 0 && (
                      <button
                        type="button"
                        data-testid="dashboard-goto-approvals"
                        onClick={() => onNavigate("approvals")}
                        className="wm-btn-primary w-full sm:w-auto sm:h-8 px-3 text-xs"
                      >
                        {m.dashboard.openApprovalsAction}
                        <ArrowRightIcon className="h-3.5 w-3.5" />
                      </button>
                    )}
                    {(summary.failedOutboxEvents > 0 || summary.dlqDeliveries > 0) && (
                      <button
                        type="button"
                        data-testid="dashboard-goto-audit"
                        onClick={() => onNavigate("audit")}
                        className="wm-btn-secondary w-full sm:w-auto sm:h-8 px-3 text-xs"
                      >
                        {m.dashboard.openAuditAction}
                        <ArrowRightIcon className="h-3.5 w-3.5" />
                      </button>
                    )}
                  </div>
                )}
              </div>
            </section>
          )}

          {/* Crisp 2x2 bento KPI ledger on mobile -> 4-column ledger on desktop */}
          <section className="ws-ledger grid grid-cols-2 lg:grid-cols-4">
            <button
              type="button"
              onClick={() => onNavigate?.("tenants")}
              className="w-full border-0 border-r border-b border-[var(--border-subtle)] bg-transparent p-4 sm:p-6 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer lg:border-b-0"
            >
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.tenantsCard}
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
              className="w-full border-0 border-b border-[var(--border-subtle)] bg-transparent p-4 sm:p-6 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer lg:border-r lg:border-b-0"
            >
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.appsCard}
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
              className="w-full border-0 border-r border-[var(--border-subtle)] bg-transparent p-4 sm:p-6 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer"
            >
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.pendingApprovalsCard}
              </div>
              <div className="mt-2 text-[1.75rem] sm:text-[2rem] font-semibold leading-none tracking-tight text-[var(--text-primary)] tabular-nums">
                {summary.pendingApprovals}
              </div>
              <p
                className={`mt-2 mb-0 text-xs ${
                  summary.pendingApprovals > 0
                    ? "font-medium text-[var(--sem-amber-text)]"
                    : "text-[var(--text-muted)]"
                }`}
              >
                {summary.pendingApprovals > 0 ? m.dashboard.pendingShort : m.common.no}
              </p>
            </button>

            <button
              type="button"
              onClick={() => onNavigate?.("audit")}
              className="w-full border-0 bg-transparent p-4 sm:p-6 text-left hover:bg-[var(--surface-hover)] transition-colors cursor-pointer"
            >
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.deliveriesCard}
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
                {m.dashboard.dlqShort}: {summary.dlqDeliveries}
              </p>
            </button>
          </section>

          {/* Clean open sync breakdown row (no extra nested card box) */}
          <section className="flex flex-col gap-3 border-t border-[var(--border-subtle)] pt-5 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between sm:pt-6">
            <div>
              <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                {m.dashboard.outboxCard}
              </h2>
              <div className="mt-1.5 flex flex-wrap items-baseline gap-6 text-sm tabular-nums">
                <span className="text-[var(--text-secondary)]">
                  {m.dashboard.pendingShort}:{" "}
                  <strong className="font-semibold text-[var(--text-primary)]">
                    {summary.pendingOutboxEvents}
                  </strong>
                </span>
                <span
                  className={
                    summary.failedOutboxEvents > 0
                      ? "text-[var(--sem-red-text)]"
                      : "text-[var(--text-secondary)]"
                  }
                >
                  {m.dashboard.failedShort}:{" "}
                  <strong className="font-semibold">{summary.failedOutboxEvents}</strong>
                </span>
              </div>
            </div>
            {onNavigate && (
              <button
                type="button"
                onClick={() => onNavigate("audit")}
                className="wm-btn-secondary w-full sm:w-auto sm:h-8 px-3 text-xs"
              >
                {m.nav.auditDlq}
                <ArrowRightIcon className="h-3.5 w-3.5" />
              </button>
            )}
          </section>
        </div>
      ) : null}
    </div>
  );
}
