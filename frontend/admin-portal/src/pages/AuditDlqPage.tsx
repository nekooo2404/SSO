import { type FormEvent, useCallback, useEffect, useState } from "react";
import { RefreshCw, RotateCw, Search } from "lucide-react";
import { apiClient } from "../api/client";
import type { AuditLogResponse, OutboxEventResponse } from "../api/types";
import { statusPillClass } from "../components/statusStyles";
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
          <h2 className="text-xl font-semibold tracking-tight text-[#eef2f8]">
            {m.auditDlq.title}
          </h2>
          <p className="mt-0.5 text-sm text-[#9fb0c9]">{m.auditDlq.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void loadAll(operationId, correlationId, statusFilter)}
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
      {feedback && (
        <div className="rounded-lg border border-emerald-500/35 bg-emerald-500/12 px-4 py-3 text-sm text-emerald-200">
          {feedback}
        </div>
      )}

      {/* Outbox & Per-App Delivery ACK Section */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-base font-semibold text-[#eef2f8]">{m.auditDlq.outboxTab}</h3>
          <div className="flex items-center gap-2 text-sm">
            <label className="flex items-center gap-2 text-xs font-medium text-[#9fb0c9]">
              <span>{m.auditDlq.statusFilter}:</span>
              <select
                value={statusFilter}
                onChange={(e) => {
                  const val = e.target.value;
                  setStatusFilter(val);
                  void loadAll(operationId, correlationId, val);
                }}
                className="obs-input w-auto py-1 px-2.5 text-xs"
              >
                <option value="">{m.auditDlq.allStatuses}</option>
                <option value="PENDING">PENDING</option>
                <option value="PUBLISHED">PUBLISHED</option>
                <option value="FAILED">FAILED</option>
              </select>
            </label>
          </div>
        </div>

        <div className="overflow-hidden rounded-xl border border-[#1e2b42] bg-[#131b2b]">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-[#1e2b42] text-sm">
              <thead className="bg-[#0e1420] text-left text-xs font-medium text-[#9fb0c9]">
                <tr>
                  <th className="px-4 py-3">{m.auditDlq.eventId}</th>
                  <th className="px-4 py-3">{m.auditDlq.eventType}</th>
                  <th className="px-4 py-3">{m.common.status}</th>
                  <th className="px-4 py-3">{m.auditDlq.attempts}</th>
                  <th className="px-4 py-3">{m.auditDlq.deliveries}</th>
                  <th className="px-4 py-3 text-right">{m.common.actions}</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#1e2b42]/70">
                {outboxEvents.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-6 text-center text-[#9fb0c9]">
                      {loading ? m.common.loading : m.common.noData}
                    </td>
                  </tr>
                ) : (
                  outboxEvents.map((ev) => (
                    <tr key={ev.id} className="hover:bg-[#192438]/60 transition-colors">
                      <td className="px-4 py-3 font-mono text-xs font-semibold text-[#60a5fa]">
                        {ev.eventId}
                        <div className="font-normal text-[#9fb0c9]">{ev.tenantSlug}</div>
                      </td>
                      <td className="px-4 py-3 font-mono text-xs text-[#dbe4f3] tabular-nums">
                        {ev.eventType} (v{ev.eventVersion})
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={`inline-flex rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                            ev.status === "FAILED"
                              ? "border border-rose-500/30 bg-rose-500/15 text-rose-300"
                              : ev.status === "PUBLISHED"
                                ? "border border-emerald-500/30 bg-emerald-500/15 text-emerald-300"
                                : "border border-amber-500/30 bg-amber-500/15 text-amber-300"
                          }`}
                        >
                          {ev.status}
                        </span>
                      </td>
                      <td className="px-4 py-3 text-xs text-[#dbe4f3] tabular-nums">
                        {ev.attempts}
                      </td>
                      <td className="px-4 py-3 text-xs">
                        {ev.deliveries.length === 0 ? (
                          <span className="text-[#7f93b0]">—</span>
                        ) : (
                          <div className="flex flex-wrap gap-1.5">
                            {ev.deliveries.map((d) => (
                              <span
                                key={d.id}
                                className={`rounded px-2 py-0.5 font-mono text-[11px] font-medium tabular-nums ${statusPillClass(
                                  d.status
                                )}`}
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
                            className="inline-flex items-center gap-1 rounded-md bg-[#2563eb] px-2.5 py-1 text-xs font-medium text-white hover:bg-[#1d4ed8] transition-colors cursor-pointer"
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
          <h3 className="text-base font-semibold text-[#eef2f8]">{m.auditDlq.auditTab}</h3>
          <form onSubmit={handleSearch} className="flex flex-wrap items-center gap-2">
            <input
              type="text"
              value={operationId}
              onChange={(e) => setOperationId(e.target.value)}
              placeholder={m.auditDlq.operationIdPlaceholder}
              className="obs-input w-48 py-1.5 text-xs font-mono"
            />
            <input
              type="text"
              value={correlationId}
              onChange={(e) => setCorrelationId(e.target.value)}
              placeholder={m.auditDlq.correlationIdPlaceholder}
              className="obs-input w-48 py-1.5 text-xs font-mono"
            />
            <button type="submit" className="obs-btn-primary py-1.5 px-3 text-xs">
              <Search className="h-3.5 w-3.5" />
              {m.auditDlq.searchButton}
            </button>
          </form>
        </div>

        <div className="overflow-hidden rounded-xl border border-[#1e2b42] bg-[#131b2b]">
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-[#1e2b42] text-sm">
              <thead className="bg-[#0e1420] text-left text-xs font-medium text-[#9fb0c9]">
                <tr>
                  <th className="px-4 py-3">{m.auditDlq.timestamp}</th>
                  <th className="px-4 py-3">{m.auditDlq.actor}</th>
                  <th className="px-4 py-3">{m.auditDlq.action}</th>
                  <th className="px-4 py-3">{m.auditDlq.target}</th>
                  <th className="px-4 py-3">{m.auditDlq.outcome}</th>
                  <th className="px-4 py-3">Correlation / Operation</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[#1e2b42]/70 text-xs">
                {auditLogs.length === 0 ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-6 text-center text-[#9fb0c9]">
                      {loading ? m.common.loading : m.common.noData}
                    </td>
                  </tr>
                ) : (
                  auditLogs.map((log) => (
                    <tr key={log.id} className="hover:bg-[#192438]/60 transition-colors">
                      <td className="px-4 py-3 font-mono text-[#9fb0c9] tabular-nums">
                        {log.createdAt}
                      </td>
                      <td className="px-4 py-3 font-mono text-[#dbe4f3]">{log.actorSub}</td>
                      <td className="px-4 py-3 font-semibold text-[#eef2f8]">{log.action}</td>
                      <td className="px-4 py-3 font-mono text-[#dbe4f3]">
                        {log.targetType ?? "—"} {log.targetId ? `(${log.targetId})` : ""}
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={`inline-flex rounded-full px-2.5 py-0.5 font-semibold ${statusPillClass(
                            log.outcome
                          )}`}
                        >
                          {log.outcome}
                        </span>
                      </td>
                      <td className="px-4 py-3 font-mono text-[11px] text-[#9fb0c9]">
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
