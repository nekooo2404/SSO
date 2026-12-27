import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { DashboardSummaryResponse } from "../api/types";
import type { NavKey } from "../App";
import {
  AlertMarkIcon,
  ArrowRightIcon,
  RefreshArrowsIcon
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
        <div className="space-y-8">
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
