import { type FormEvent, useCallback, useEffect, useState } from "react";
import { RefreshCw, RotateCw, Search } from "lucide-react";
import { apiClient } from "../api/client";
import type { AuditLogResponse, OutboxEventResponse } from "../api/types";
import { messages, type Locale } from "../i18n/messages";

interface AuditDlqPageProps {
  locale: Locale;
}

export function AuditDlqPage({ locale }: AuditDlqPageProps) {
  const m = messages[locale];
  const [auditLogs, setAuditLogs] = useState<AuditLogResponse[]>([]);
  const [outboxEvents, setOutboxEvents] = useState<OutboxEventResponse[]>([]);
  const [operationId, setOperationId] = useState("");
  const [correlationId, setCorrelationId] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

  const loadAll = useCallback(
    async (opId?: string, corrId?: string, status?: string) => {
      setLoading(true);
      setError(null);
      try {
        const [logs, events] = await Promise.all([
          apiClient.listAuditLogs({
            operationId: opId || undefined,
            correlationId: corrId || undefined
          }),
          apiClient.listOutbox({
            status: status || undefined
          })
        ]);
        setAuditLogs(logs);
        setOutboxEvents(events);
      } catch (err) {
        setError(err instanceof Error ? err.message : "Failed to load audit & outbox");
      } finally {
        setLoading(false);
      }
    },
    []
  );

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  function handleSearch(e: FormEvent) {
    e.preventDefault();
    void loadAll(operationId, correlationId, statusFilter);
  }

  async function handleRetry(eventId: string) {
    setError(null);
    setFeedback(null);
    try {
      await apiClient.retryOutboxEvent(eventId);
      setFeedback(`${m.auditDlq.retriedSuccess}: ${eventId}`);
      await loadAll(operationId, correlationId, statusFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Retry failed");
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-xl font-semibold text-slate-900">{m.auditDlq.title}</h2>
          <p className="text-sm text-slate-600">{m.auditDlq.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void loadAll(operationId, correlationId, statusFilter)}
          className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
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
      {feedback && (
        <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
          {feedback}
        </div>
      )}

      {/* Outbox & Per-App Delivery ACK Section */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-base font-semibold text-slate-900">{m.auditDlq.outboxTab}</h3>
          <div className="flex items-center gap-2 text-sm">
            <label className="text-xs font-medium text-slate-600">
              {m.auditDlq.statusFilter}:
              <select
                value={statusFilter}
                onChange={(e) => {
                  const val = e.target.value;
                  setStatusFilter(val);
                  void loadAll(operationId, correlationId, val);
                }}
                className="ml-2 rounded-lg border border-slate-300 bg-white px-2.5 py-1 text-xs"
              >
                <option value="">{m.auditDlq.allStatuses}</option>
                <option value="PENDING">PENDING</option>
                <option value="PUBLISHED">PUBLISHED</option>
                <option value="FAILED">FAILED</option>
              </select>
            </label>
          </div>
        </div>

        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50 text-left text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-4 py-3">{m.auditDlq.eventId}</th>
                  <th className="px-4 py-3">{m.auditDlq.eventType}</th>
                  <th className="px-4 py-3">{m.common.status}</th>
                  <th className="px-4 py-3">{m.auditDlq.attempts}</th>
                  <th className="px-4 py-3">{m.auditDlq.deliveries}</th>
                  <th className="px-4 py-3 text-right">{m.common.actions}</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {outboxEvents.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-6 text-center text-slate-500">
                      {loading ? m.common.loading : m.common.noData}
                    </td>
                  </tr>
                ) : (
                  outboxEvents.map((ev) => (
                    <tr key={ev.id} className="hover:bg-slate-50/70">
                      <td className="px-4 py-3 font-mono text-xs font-semibold text-[#0f4c81]">
                        {ev.eventId}
                        <div className="font-normal text-slate-500">{ev.tenantSlug}</div>
                      </td>
                      <td className="px-4 py-3 font-mono text-xs text-slate-800">
                        {ev.eventType} (v{ev.eventVersion})
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={`inline-flex rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                            ev.status === "FAILED"
                              ? "bg-rose-100 text-rose-800"
                              : ev.status === "PUBLISHED"
                                ? "bg-emerald-100 text-emerald-800"
                                : "bg-amber-100 text-amber-800"
                          }`}
                        >
                          {ev.status}
                        </span>
                      </td>
                      <td className="px-4 py-3 text-xs text-slate-700">{ev.attempts}</td>
                      <td className="px-4 py-3 text-xs">
                        {ev.deliveries.length === 0 ? (
                          <span className="text-slate-400">—</span>
                        ) : (
                          <div className="flex flex-wrap gap-1.5">
                            {ev.deliveries.map((d) => (
                              <span
                                key={d.id}
                                className={`rounded px-2 py-0.5 font-mono text-[11px] font-medium ${
                                  d.status === "ACKED"
                                    ? "bg-emerald-50 text-emerald-800"
                                    : d.status === "DLQ" || d.status === "FAILED"
                                      ? "bg-rose-50 text-rose-800"
                                      : "bg-slate-100 text-slate-700"
                                }`}
                              >
                                {d.applicationId.slice(0, 8)}:{d.status} ({d.attempts})
                              </span>
                            ))}
                          </div>
                        )}
                      </td>
                      <td className="px-4 py-3 text-right">
                        {ev.status === "FAILED" && (
                          <button
                            type="button"
                            data-testid={`retry-outbox-btn-${ev.eventId}`}
                            onClick={() => void handleRetry(ev.eventId)}
                            className="inline-flex items-center gap-1 rounded-md bg-[#0f4c81] px-2.5 py-1 text-xs font-medium text-white hover:bg-[#0a3860]"
                          >
                            <RotateCw className="h-3.5 w-3.5" />
                            {m.auditDlq.retryButton}
                          </button>
                        )}
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      </section>

      {/* Audit Logs Section */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h3 className="text-base font-semibold text-slate-900">{m.auditDlq.auditTab}</h3>
          <form onSubmit={handleSearch} className="flex flex-wrap items-center gap-2">
            <input
              type="text"
              value={operationId}
              onChange={(e) => setOperationId(e.target.value)}
              placeholder={m.auditDlq.operationIdPlaceholder}
              className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs"
            />
            <input
              type="text"
              value={correlationId}
              onChange={(e) => setCorrelationId(e.target.value)}
              placeholder={m.auditDlq.correlationIdPlaceholder}
              className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs"
            />
            <button
              type="submit"
              className="inline-flex items-center gap-1 rounded-lg bg-[#0f4c81] px-3 py-1.5 text-xs font-medium text-white hover:bg-[#0a3860]"
            >
              <Search className="h-3.5 w-3.5" />
              {m.auditDlq.searchButton}
            </button>
          </form>
        </div>

        <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50 text-left text-xs font-semibold uppercase tracking-wide text-slate-500">
                <tr>
                  <th className="px-4 py-3">{m.auditDlq.timestamp}</th>
                  <th className="px-4 py-3">{m.auditDlq.actor}</th>
                  <th className="px-4 py-3">{m.auditDlq.action}</th>
                  <th className="px-4 py-3">{m.auditDlq.target}</th>
                  <th className="px-4 py-3">{m.auditDlq.outcome}</th>
                  <th className="px-4 py-3">Correlation / Operation</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-xs">
                {auditLogs.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-6 text-center text-slate-500">
                      {loading ? m.common.loading : m.common.noData}
                    </td>
                  </tr>
                ) : (
                  auditLogs.map((log) => (
                    <tr key={log.id} className="hover:bg-slate-50/70">
                      <td className="px-4 py-3 font-mono text-slate-600">{log.createdAt}</td>
                      <td className="px-4 py-3 font-mono text-slate-800">{log.actorSub}</td>
                      <td className="px-4 py-3 font-semibold text-slate-900">{log.action}</td>
                      <td className="px-4 py-3 font-mono text-slate-700">
                        {log.targetType ?? "—"} {log.targetId ? `(${log.targetId})` : ""}
                      </td>
                      <td className="px-4 py-3">
                        <span className="rounded-full bg-slate-100 px-2 py-0.5 font-semibold text-slate-800">
                          {log.outcome}
                        </span>
                      </td>
                      <td className="px-4 py-3 font-mono text-[11px] text-slate-500">
                        <div>corr: {log.correlationId ?? "—"}</div>
                        <div>op: {log.operationId ?? "—"}</div>
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      </section>
    </div>
  );
}
