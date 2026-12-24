import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { apiClient } from "../api/client";
import type { AuditLogResponse, OutboxEventResponse } from "../api/types";
import { RefreshArrowsIcon, SearchGlassIcon } from "../components/Icons";
import { statusPillClass } from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface AuditDlqPageProps {
  locale: Locale;
}

export function AuditDlqPage({ locale }: AuditDlqPageProps) {
  const m = messages[locale];
  const outboxHeadingId = useId();
  const auditHeadingId = useId();
  const statusFilterId = useId();
  const opInputId = useId();
  const corrInputId = useId();

  const [auditLogs, setAuditLogs] = useState<AuditLogResponse[]>([]);
  const [outboxEvents, setOutboxEvents] = useState<OutboxEventResponse[]>([]);
  const [operationId, setOperationId] = useState("");
  const [correlationId, setCorrelationId] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

  const loadAll = useCallback(async (opId?: string, corrId?: string, status?: string) => {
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
  }, []);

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
    <div className="wm-enter space-y-8">
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[#EAEAEA] pb-5">
        <div>
          <h1 className="font-editorial m-0 text-3xl font-semibold text-[#111111]">
            {m.auditDlq.title}
          </h1>
          <p className="mt-1.5 text-sm text-[#5F5E5B]">{m.auditDlq.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void loadAll(operationId, correlationId, statusFilter)}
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
      {feedback && (
        <div
          role="status"
          className="rounded-md border border-[#D2E3CF] bg-[#EDF3EC] px-4 py-3 text-sm text-[#27512B]"
        >
          {feedback}
        </div>
      )}

      {/* Outbox & Per-App Delivery ACK Section */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id={outboxHeadingId} className="m-0 text-base font-semibold text-[#111111]">
            {m.auditDlq.outboxTab}
          </h2>
          <div className="flex items-center gap-2 text-sm">
            <label htmlFor={statusFilterId} className="text-xs font-medium text-[#5F5E5B]">
              {m.auditDlq.statusFilter}:
            </label>
            <select
              id={statusFilterId}
              value={statusFilter}
              onChange={(e) => {
                const val = e.target.value;
                setStatusFilter(val);
                void loadAll(operationId, correlationId, val);
              }}
              className="wm-input w-auto py-1 px-2.5 text-xs"
            >
              <option value="">{m.auditDlq.allStatuses}</option>
              <option value="PENDING">PENDING</option>
              <option value="PUBLISHED">PUBLISHED</option>
              <option value="FAILED">FAILED</option>
            </select>
          </div>
        </div>

        <div tabIndex={0} role="region" aria-labelledby={outboxHeadingId} className="wm-table-region">
          <table className="min-w-full divide-y divide-[#EAEAEA] text-sm">
            <thead className="text-left text-xs font-medium text-[#5F5E5B]">
              <tr>
                <th scope="col" className="px-4 py-3">{m.auditDlq.eventId}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.eventType}</th>
                <th scope="col" className="px-4 py-3">{m.common.status}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.attempts}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.deliveries}</th>
                <th scope="col" className="px-4 py-3 text-right">{m.common.actions}</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#EAEAEA]">
              {outboxEvents.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-8 text-center text-[#5F5E5B]">
                    {loading ? m.common.loading : m.common.noData}
                  </td>
                </tr>
              ) : (
                outboxEvents.map((ev) => (
                  <tr key={ev.id} className="hover:bg-[#FBFBFA] transition-colors">
                    <th
                      scope="row"
                      className="px-4 py-3 text-left font-mono text-xs font-semibold text-[#111111]"
                    >
                      {ev.eventId}
                      <div className="font-normal text-[#5F5E5B]">{ev.tenantSlug}</div>
                    </th>
                    <td className="px-4 py-3 font-mono text-xs text-[#2F3437] tabular-nums">
                      {ev.eventType} (v{ev.eventVersion})
                    </td>
                    <td className="px-4 py-3">
                      <span className={`wm-pill ${statusPillClass(ev.status)}`}>{ev.status}</span>
                    </td>
                    <td className="px-4 py-3 text-xs text-[#2F3437] tabular-nums">
                      {ev.attempts}
                    </td>
                    <td className="px-4 py-3 text-xs">
                      {ev.deliveries.length === 0 ? (
                        <span className="text-[#5F5E5B]">—</span>
                      ) : (
                        <div className="flex flex-wrap gap-1.5">
                          {ev.deliveries.map((d) => (
                            <span
                              key={d.id}
                              className={`wm-pill font-mono tabular-nums ${statusPillClass(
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
                          className="wm-btn-primary py-1 px-2.5 text-xs"
                        >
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
      </section>

      {/* Audit Logs Section */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <h2 id={auditHeadingId} className="m-0 text-base font-semibold text-[#111111]">
            {m.auditDlq.auditTab}
          </h2>
          <div role="search">
            <form onSubmit={handleSearch} className="flex flex-wrap items-end gap-2">
              <div>
                <label htmlFor={opInputId} className="mb-1 block text-[11px] font-medium text-[#5F5E5B]">
                  {m.auditDlq.operationIdLabel}
                </label>
                <input
                  id={opInputId}
                  name="operationId"
                  type="search"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={operationId}
                  onChange={(e) => setOperationId(e.target.value)}
                  placeholder={m.auditDlq.operationIdPlaceholder}
                  className="wm-input w-48 py-1.5 text-xs font-mono"
                />
              </div>
              <div>
                <label htmlFor={corrInputId} className="mb-1 block text-[11px] font-medium text-[#5F5E5B]">
                  {m.auditDlq.correlationIdLabel}
                </label>
                <input
                  id={corrInputId}
                  name="correlationId"
                  type="search"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={correlationId}
                  onChange={(e) => setCorrelationId(e.target.value)}
                  placeholder={m.auditDlq.correlationIdPlaceholder}
                  className="wm-input w-48 py-1.5 text-xs font-mono"
                />
              </div>
              <button type="submit" className="wm-btn-primary py-1.5 px-3 text-xs">
                <SearchGlassIcon className="h-3.5 w-3.5" />
                {m.auditDlq.searchButton}
              </button>
            </form>
          </div>
        </div>

        <div tabIndex={0} role="region" aria-labelledby={auditHeadingId} className="wm-table-region">
          <table className="min-w-full divide-y divide-[#EAEAEA] text-sm">
            <thead className="text-left text-xs font-medium text-[#5F5E5B]">
              <tr>
                <th scope="col" className="px-4 py-3">{m.auditDlq.timestamp}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.actor}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.action}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.target}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.outcome}</th>
                <th scope="col" className="px-4 py-3">Correlation / Operation</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#EAEAEA] text-xs">
              {auditLogs.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-8 text-center text-[#5F5E5B]">
                    {loading ? m.common.loading : m.common.noData}
                  </td>
                </tr>
              ) : (
                auditLogs.map((log) => (
                  <tr key={log.id} className="hover:bg-[#FBFBFA] transition-colors">
                    <td className="px-4 py-3 font-mono text-[#5F5E5B] tabular-nums">
                      {log.createdAt}
                    </td>
                    <td className="px-4 py-3 font-mono text-[#2F3437]">{log.actorSub}</td>
                    <th scope="row" className="px-4 py-3 text-left font-semibold text-[#111111]">
                      {log.action}
                    </th>
                    <td className="px-4 py-3 font-mono text-[#2F3437]">
                      {log.targetType ?? "—"} {log.targetId ? `(${log.targetId})` : ""}
                    </td>
                    <td className="px-4 py-3">
                      <span className={`wm-pill ${statusPillClass(log.outcome)}`}>
                        {log.outcome}
                      </span>
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] text-[#5F5E5B]">
                      <div>corr: {log.correlationId ?? "—"}</div>
                      <div>op: {log.operationId ?? "—"}</div>
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
