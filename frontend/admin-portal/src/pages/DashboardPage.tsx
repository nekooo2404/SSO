import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { DashboardSummaryResponse } from "../api/types";
import type { NavKey } from "../App";
import {
  AlertMarkIcon,
  ArrowRightIcon,
  CheckMarkIcon,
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
    <div className="wm-enter space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[var(--border-subtle)] pb-5">
        <div>
          <h1 className="font-editorial m-0 text-2xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {m.dashboard.title}
          </h1>
          <p className="mt-1.5 mb-0 text-sm text-[var(--text-secondary)]">{m.dashboard.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="wm-btn-secondary"
        >
          <RefreshArrowsIcon
            className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
          />
          {m.common.refresh}
        </button>
      </div>

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}

      {loading && !summary ? (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4" aria-label={m.common.loading}>
          <div className="wm-skeleton h-28" />
          <div className="wm-skeleton h-28" />
          <div className="wm-skeleton h-28" />
          <div className="wm-skeleton h-28" />
        </div>
      ) : summary ? (
        <div className="space-y-6">
          {/* Primary moment: actionable status strip */}
          <section
            aria-label={m.dashboard.attentionHeading}
            className={`rounded-xl border p-5 ${
              hasUrgentQueue ? "wm-alert-warning" : "wm-alert-success"
            }`}
          >
            <div className="flex flex-wrap items-center justify-between gap-4">
              <div className="flex items-start gap-3">
                {hasUrgentQueue ? (
                  <AlertMarkIcon className="mt-0.5 h-5 w-5 shrink-0" />
                ) : (
                  <CheckMarkIcon className="mt-0.5 h-5 w-5 shrink-0" />
                )}
                <div>
                  <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                    {m.dashboard.attentionHeading}
                  </h2>
                  {hasUrgentQueue ? (
                    <p className="mt-1 mb-0 text-xs tabular-nums">
                      {m.dashboard.pendingApprovalsCard}:{" "}
                      <strong className="font-semibold">{summary.pendingApprovals}</strong>
                      {" · "}
                      {m.dashboard.failedShort}:{" "}
                      <strong className="font-semibold">{summary.failedOutboxEvents}</strong>
                      {" · "}
                      {m.dashboard.dlqShort}:{" "}
                      <strong className="font-semibold">{summary.dlqDeliveries}</strong>
                    </p>
                  ) : (
                    <p className="mt-1 mb-0 text-xs">{m.dashboard.attentionClear}</p>
                  )}
                </div>
              </div>

              {onNavigate && (
                <div className="flex flex-wrap items-center gap-2">
                  {summary.pendingApprovals > 0 && (
                    <button
                      type="button"
                      data-testid="dashboard-goto-approvals"
                      onClick={() => onNavigate("approvals")}
                      className="wm-btn-primary h-8 px-3 text-xs"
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
                      className="wm-btn-secondary h-8 px-3 text-xs"
                    >
                      {m.dashboard.openAuditAction}
                      <ArrowRightIcon className="h-3.5 w-3.5" />
                    </button>
                  )}
                </div>
              )}
            </div>
          </section>

          {/* Clean stat cards: label, figure, comparison meta — zero decorative filler */}
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <div className="wm-card p-5">
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.tenantsCard}
              </div>
              <div className="mt-3 text-3xl font-medium text-[var(--text-primary)] tabular-nums">
                {summary.totalTenants}
              </div>
              <p className="mt-2 mb-0 text-xs text-[var(--text-muted)] tabular-nums">
                {m.dashboard.activeLabel}:{" "}
                <span className="font-medium text-[var(--sem-green-text)]">
                  {summary.activeTenants}
                </span>
              </p>
            </div>

            <div className="wm-card p-5">
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.appsCard}
              </div>
              <div className="mt-3 text-3xl font-medium text-[var(--text-primary)] tabular-nums">
                {summary.totalApps}
              </div>
              <p className="mt-2 mb-0 text-xs text-[var(--text-muted)] tabular-nums">
                {m.dashboard.activeLabel}:{" "}
                <span className="font-medium text-[var(--sem-green-text)]">
                  {summary.activeApps}
                </span>
              </p>
            </div>

            <div className="wm-card p-5">
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.pendingApprovalsCard}
              </div>
              <div className="mt-3 text-3xl font-medium text-[var(--text-primary)] tabular-nums">
                {summary.pendingApprovals}
              </div>
              <p className="mt-2 mb-0 text-xs text-[var(--text-muted)]">
                {summary.pendingApprovals > 0 ? m.dashboard.pendingShort : m.common.no}
              </p>
            </div>

            <div className="wm-card p-5">
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.deliveriesCard}
              </div>
              <div className="mt-3 text-3xl font-medium text-[var(--text-primary)] tabular-nums">
                {summary.pendingDeliveries}
              </div>
              <p
                className={`mt-2 mb-0 text-xs tabular-nums ${
                  summary.dlqDeliveries > 0
                    ? "text-[var(--sem-red-text)]"
                    : "text-[var(--text-muted)]"
                }`}
              >
                {m.dashboard.dlqShort}: {summary.dlqDeliveries}
              </p>
            </div>
          </div>

          {/* Secondary sync overview row */}
          <div className="wm-card p-5 flex flex-wrap items-center justify-between gap-4">
            <div>
              <div className="text-xs font-medium text-[var(--text-secondary)]">
                {m.dashboard.outboxCard}
              </div>
              <div className="mt-1 flex flex-wrap items-baseline gap-4 text-sm tabular-nums">
                <span className="text-[var(--text-primary)]">
                  {m.dashboard.pendingShort}:{" "}
                  <strong className="font-semibold">{summary.pendingOutboxEvents}</strong>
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
                className="wm-btn-secondary h-8 px-3 text-xs"
              >
                {m.nav.auditDlq}
                <ArrowRightIcon className="h-3.5 w-3.5" />
              </button>
            )}
          </div>
        </div>
      ) : null}
    </div>
  );
}
