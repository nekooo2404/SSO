import { useCallback, useEffect, useState } from "react";
import {
  Activity,
  AlertTriangle,
  AppWindow,
  Building2,
  RefreshCw,
  Send,
  ShieldCheck
} from "lucide-react";
import { apiClient } from "../api/client";
import type { DashboardSummaryResponse } from "../api/types";
import { messages, type Locale } from "../i18n/messages";

interface DashboardPageProps {
  locale: Locale;
}

export function DashboardPage({ locale }: DashboardPageProps) {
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

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-[#eef2f8]">
            {m.dashboard.title}
          </h2>
          <p className="mt-0.5 text-sm text-[#9fb0c9]">{m.dashboard.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="obs-btn-secondary"
        >
          <RefreshCw className={`h-4 w-4 text-[#9fb0c9] ${loading ? "animate-spin" : ""}`} />
          {m.common.refresh}
        </button>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-lg border border-rose-500/35 bg-rose-500/12 px-4 py-3 text-sm text-rose-200"
        >
          {error}
        </div>
      )}

      {loading && !summary ? (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5" aria-label={m.common.loading}>
          {Array.from({ length: 5 }).map((_, idx) => (
            <div
              key={idx}
              className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5 space-y-3"
            >
              <div className="obs-skeleton h-3.5 w-24" />
              <div className="obs-skeleton h-8 w-14" />
              <div className="obs-skeleton h-3 w-20" />
            </div>
          ))}
        </div>
      ) : summary ? (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5">
          <div className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-medium text-[#9fb0c9]">{m.dashboard.tenantsCard}</span>
              <Building2 className="h-4 w-4 text-[#60a5fa]" />
            </div>
            <div className="mt-3 text-3xl font-semibold tracking-tight text-[#eef2f8] tabular-nums">
              {summary.totalTenants}
            </div>
            <p className="mt-1.5 text-xs text-emerald-300 tabular-nums">
              {m.dashboard.activeLabel}: <strong>{summary.activeTenants}</strong>
            </p>
          </div>

          <div className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-medium text-[#9fb0c9]">{m.dashboard.appsCard}</span>
              <AppWindow className="h-4 w-4 text-[#60a5fa]" />
            </div>
            <div className="mt-3 text-3xl font-semibold tracking-tight text-[#eef2f8] tabular-nums">
              {summary.totalApps}
            </div>
            <p className="mt-1.5 text-xs text-emerald-300 tabular-nums">
              {m.dashboard.activeLabel}: <strong>{summary.activeApps}</strong>
            </p>
          </div>

          <div className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-medium text-[#9fb0c9]">
                {m.dashboard.pendingApprovalsCard}
              </span>
              <ShieldCheck className="h-4 w-4 text-amber-400" />
            </div>
            <div className="mt-3 text-3xl font-semibold tracking-tight text-[#eef2f8] tabular-nums">
              {summary.pendingApprovals}
            </div>
            <p className="mt-1.5 text-xs text-amber-300">Maker-Checker</p>
          </div>

          <div className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-medium text-[#9fb0c9]">{m.dashboard.outboxCard}</span>
              <Send className="h-4 w-4 text-[#60a5fa]" />
            </div>
            <div className="mt-3 flex items-baseline gap-2.5">
              <span className="text-3xl font-semibold tracking-tight text-[#eef2f8] tabular-nums">
                {summary.pendingOutboxEvents}
              </span>
              <span className="text-xs text-[#9fb0c9]">{m.dashboard.pendingShort}</span>
            </div>
            <p
              className={`mt-1.5 text-xs tabular-nums ${
                summary.failedOutboxEvents > 0 ? "text-rose-300" : "text-[#9fb0c9]"
              }`}
            >
              {m.dashboard.failedShort}: <strong>{summary.failedOutboxEvents}</strong>
            </p>
          </div>

          <div className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-medium text-[#9fb0c9]">
                {m.dashboard.deliveriesCard}
              </span>
              {summary.dlqDeliveries > 0 ? (
                <AlertTriangle className="h-4 w-4 text-rose-400" />
              ) : (
                <Activity className="h-4 w-4 text-emerald-400" />
              )}
            </div>
            <div className="mt-3 flex items-baseline gap-2.5">
              <span className="text-3xl font-semibold tracking-tight text-[#eef2f8] tabular-nums">
                {summary.pendingDeliveries}
              </span>
              <span className="text-xs text-[#9fb0c9]">{m.dashboard.pendingShort}</span>
            </div>
            <p
              className={`mt-1.5 text-xs tabular-nums ${
                summary.dlqDeliveries > 0 ? "text-rose-300" : "text-emerald-300"
              }`}
            >
              {m.dashboard.dlqShort}: <strong>{summary.dlqDeliveries}</strong>
            </p>
          </div>
        </div>
      ) : null}
    </div>
  );
}
