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
          <h2 className="text-xl font-semibold text-slate-900">{m.dashboard.title}</h2>
          <p className="text-sm text-slate-600">{m.dashboard.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          disabled={loading}
          className="inline-flex items-center gap-2 rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
        >
          <RefreshCw className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
          {m.common.refresh}
        </button>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">
          {error}
        </div>
      )}

      {loading && !summary ? (
        <div className="rounded-xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-500">
          {m.common.loading}
        </div>
      ) : summary ? (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5">
          <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium uppercase tracking-wide text-slate-500">
                {m.dashboard.tenantsCard}
              </span>
              <Building2 className="h-5 w-5 text-[#0f4c81]" />
            </div>
            <div className="mt-3 text-3xl font-bold text-slate-900">{summary.totalTenants}</div>
            <p className="mt-1 text-xs text-emerald-700">
              {m.dashboard.activeLabel}: <strong>{summary.activeTenants}</strong>
            </p>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium uppercase tracking-wide text-slate-500">
                {m.dashboard.appsCard}
              </span>
              <AppWindow className="h-5 w-5 text-[#0f4c81]" />
            </div>
            <div className="mt-3 text-3xl font-bold text-slate-900">{summary.totalApps}</div>
            <p className="mt-1 text-xs text-emerald-700">
              {m.dashboard.activeLabel}: <strong>{summary.activeApps}</strong>
            </p>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium uppercase tracking-wide text-slate-500">
                {m.dashboard.pendingApprovalsCard}
              </span>
              <ShieldCheck className="h-5 w-5 text-amber-600" />
            </div>
            <div className="mt-3 text-3xl font-bold text-slate-900">{summary.pendingApprovals}</div>
            <p className="mt-1 text-xs text-amber-700">Maker-Checker</p>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium uppercase tracking-wide text-slate-500">
                {m.dashboard.outboxCard}
              </span>
              <Send className="h-5 w-5 text-[#0f4c81]" />
            </div>
            <div className="mt-3 flex items-baseline gap-3">
              <span className="text-3xl font-bold text-slate-900">
                {summary.pendingOutboxEvents}
              </span>
              <span className="text-xs text-slate-500">{m.dashboard.pendingShort}</span>
            </div>
            <p className="mt-1 text-xs text-rose-700">
              {m.dashboard.failedShort}: <strong>{summary.failedOutboxEvents}</strong>
            </p>
          </div>

          <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium uppercase tracking-wide text-slate-500">
                {m.dashboard.deliveriesCard}
              </span>
              {summary.dlqDeliveries > 0 ? (
                <AlertTriangle className="h-5 w-5 text-rose-600" />
              ) : (
                <Activity className="h-5 w-5 text-emerald-600" />
              )}
            </div>
            <div className="mt-3 flex items-baseline gap-3">
              <span className="text-3xl font-bold text-slate-900">{summary.pendingDeliveries}</span>
              <span className="text-xs text-slate-500">{m.dashboard.pendingShort}</span>
            </div>
            <p className="mt-1 text-xs text-rose-700">
              {m.dashboard.dlqShort}: <strong>{summary.dlqDeliveries}</strong>
            </p>
          </div>
        </div>
      ) : null}
    </div>
  );
}
