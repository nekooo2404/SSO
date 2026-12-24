import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { DashboardSummaryResponse } from "../api/types";
import type { NavKey } from "../App";
import {
  AlertMarkIcon,
  AppGridIcon,
  ApprovalCheckIcon,
  ArrowRightIcon,
  BuildingIcon,
  CheckMarkIcon,
  LedgerScrollIcon,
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
    <div className="wm-enter space-y-8">
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[#EAEAEA] pb-5">
        <div>
          <h1 className="font-editorial m-0 text-3xl font-semibold text-[#111111]">
            {m.dashboard.title}
          </h1>
          <p className="mt-1.5 text-sm text-[#5F5E5B]">{m.dashboard.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="wm-btn-secondary"
        >
          <RefreshArrowsIcon className={`h-4 w-4 text-[#5F5E5B] ${loading ? "animate-spin" : ""}`} />
          {m.common.refresh}
        </button>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
        >
          {error}
        </div>
      )}

      {loading && !summary ? (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-6" aria-label={m.common.loading}>
          <div className="wm-skeleton h-32 lg:col-span-3" />
          <div className="wm-skeleton h-32 lg:col-span-3" />
          <div className="wm-skeleton h-28 lg:col-span-2" />
          <div className="wm-skeleton h-28 lg:col-span-2" />
          <div className="wm-skeleton h-28 lg:col-span-2" />
        </div>
      ) : summary ? (
        <div className="space-y-6">
          {/* Bright spot: immediate operator action strip for Approvals & Outbox/DLQ */}
          <section
            aria-label={m.dashboard.attentionHeading}
            className={`rounded-lg border p-5 ${
              hasUrgentQueue
                ? "border-[#EFE0B2] bg-[#FBF3DB]/65"
                : "border-[#D2E3CF] bg-[#EDF3EC]/65"
            }`}
          >
            <div className="flex flex-wrap items-center justify-between gap-4">
              <div className="flex items-start gap-3">
                {hasUrgentQueue ? (
                  <AlertMarkIcon className="mt-0.5 h-5 w-5 shrink-0 text-[#7A5100]" />
                ) : (
                  <CheckMarkIcon className="mt-0.5 h-5 w-5 shrink-0 text-[#27512B]" />
                )}
                <div>
                  <h2 className="m-0 text-sm font-semibold text-[#111111]">
                    {m.dashboard.attentionHeading}
                  </h2>
                  {hasUrgentQueue ? (
                    <p className="mt-1 mb-0 text-xs text-[#2F3437] tabular-nums">
                      {m.dashboard.pendingApprovalsCard}: <strong>{summary.pendingApprovals}</strong>
                      {" · "}
                      {m.dashboard.failedShort}: <strong>{summary.failedOutboxEvents}</strong>
                      {" · "}
                      {m.dashboard.dlqShort}: <strong>{summary.dlqDeliveries}</strong>
                    </p>
                  ) : (
                    <p className="mt-1 mb-0 text-xs text-[#27512B]">{m.dashboard.attentionClear}</p>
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
                      className="wm-btn-primary py-1.5 px-3 text-xs"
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
                      className="wm-btn-secondary py-1.5 px-3 text-xs"
                    >
                      {m.dashboard.openAuditAction}
                      <ArrowRightIcon className="h-3.5 w-3.5" />
                    </button>
                  )}
                </div>
              )}
            </div>
          </section>

          {/* Asymmetrical Flat Bento Ledger Grid (1px #EAEAEA borders, generous whitespace) */}
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-6">
            <div className="wm-card wm-card-interactive p-6 lg:col-span-3 flex flex-col justify-between">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-medium text-[#5F5E5B]">
                  {m.dashboard.pendingApprovalsCard}
                </span>
                <ApprovalCheckIcon className="h-4 w-4 text-[#5F5E5B]" />
              </div>
              <div className="mt-4 flex items-baseline justify-between gap-4">
                <span className="font-editorial text-4xl font-semibold text-[#111111] tabular-nums">
                  {summary.pendingApprovals}
                </span>
                <span
                  className={`wm-pill ${
                    summary.pendingApprovals > 0
                      ? "border border-[#EFE0B2] bg-[#FBF3DB] text-[#7A5100]"
                      : "border border-[#D2E3CF] bg-[#EDF3EC] text-[#27512B]"
                  }`}
                >
                  Maker-Checker
                </span>
              </div>
            </div>

            <div className="wm-card wm-card-interactive p-6 lg:col-span-3 flex flex-col justify-between">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-medium text-[#5F5E5B]">
                  {m.dashboard.deliveriesCard}
                </span>
                <LedgerScrollIcon className="h-4 w-4 text-[#5F5E5B]" />
              </div>
              <div className="mt-4 flex items-baseline justify-between gap-4">
                <div className="flex items-baseline gap-2">
                  <span className="font-editorial text-4xl font-semibold text-[#111111] tabular-nums">
                    {summary.pendingDeliveries}
                  </span>
                  <span className="text-xs text-[#5F5E5B]">{m.dashboard.pendingShort}</span>
                </div>
                <span
                  className={`wm-pill tabular-nums ${
                    summary.dlqDeliveries > 0
                      ? "border border-[#F5CFD1] bg-[#FDEBEC] text-[#8F2624]"
                      : "border border-[#D2E3CF] bg-[#EDF3EC] text-[#27512B]"
                  }`}
                >
                  {m.dashboard.dlqShort}: {summary.dlqDeliveries}
                </span>
              </div>
            </div>

            <div className="wm-card p-6 lg:col-span-2">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-medium text-[#5F5E5B]">
                  {m.dashboard.tenantsCard}
                </span>
                <BuildingIcon className="h-4 w-4 text-[#5F5E5B]" />
              </div>
              <div className="mt-4 text-3xl font-semibold tracking-tight text-[#111111] tabular-nums">
                {summary.totalTenants}
              </div>
              <p className="mt-2 mb-0 text-xs text-[#5F5E5B] tabular-nums">
                {m.dashboard.activeLabel}:{" "}
                <strong className="font-semibold text-[#27512B]">{summary.activeTenants}</strong>
              </p>
            </div>

            <div className="wm-card p-6 lg:col-span-2">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-medium text-[#5F5E5B]">{m.dashboard.appsCard}</span>
                <AppGridIcon className="h-4 w-4 text-[#5F5E5B]" />
              </div>
              <div className="mt-4 text-3xl font-semibold tracking-tight text-[#111111] tabular-nums">
                {summary.totalApps}
              </div>
              <p className="mt-2 mb-0 text-xs text-[#5F5E5B] tabular-nums">
                {m.dashboard.activeLabel}:{" "}
                <strong className="font-semibold text-[#27512B]">{summary.activeApps}</strong>
              </p>
            </div>

            <div className="wm-card p-6 lg:col-span-2">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-medium text-[#5F5E5B]">{m.dashboard.outboxCard}</span>
                <LedgerScrollIcon className="h-4 w-4 text-[#5F5E5B]" />
              </div>
              <div className="mt-4 flex items-baseline gap-2">
                <span className="text-3xl font-semibold tracking-tight text-[#111111] tabular-nums">
                  {summary.pendingOutboxEvents}
                </span>
                <span className="text-xs text-[#5F5E5B]">{m.dashboard.pendingShort}</span>
              </div>
              <p
                className={`mt-2 mb-0 text-xs tabular-nums ${
                  summary.failedOutboxEvents > 0 ? "text-[#8F2624]" : "text-[#5F5E5B]"
                }`}
              >
                {m.dashboard.failedShort}: <strong>{summary.failedOutboxEvents}</strong>
              </p>
            </div>
          </div>
        </div>
      ) : null}
    </div>
  );
}
