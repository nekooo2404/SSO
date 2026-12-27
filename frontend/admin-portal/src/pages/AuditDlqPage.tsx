import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { apiClient } from "../api/client";
import type { AuditLogResponse, OutboxEventResponse } from "../api/types";
import { RefreshArrowsIcon, SearchGlassIcon } from "../components/Icons";
import { statusDotClass, statusLabel, statusPillClass } from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface AuditDlqPageProps {
  locale: Locale;
}

const PAGE_SIZE = 50;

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
  const [outboxOffset, setOutboxOffset] = useState(0);
  const [auditOffset, setAuditOffset] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

  const loadAll = useCallback(
    async (opId?: string, corrId?: string, status?: string, nextOutboxOffset = 0, nextAuditOffset = 0) => {
      setLoading(true);
      setError(null);
      try {
        const [logs, events] = await Promise.all([
          apiClient.listAuditLogs({
            operationId: opId || undefined,
            correlationId: corrId || undefined,
            limit: PAGE_SIZE,
            offset: nextAuditOffset
          }),
          apiClient.listOutbox({
            status: status || undefined,
            limit: PAGE_SIZE,
            offset: nextOutboxOffset
          })
        ]);
        setAuditLogs(logs);
        setOutboxEvents(events);
      } catch (err) {
        setError(err instanceof Error ? err.message : "Failed to load activity logs");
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
    setAuditOffset(0);
    void loadAll(operationId, correlationId, statusFilter, outboxOffset, 0);
  }

  async function handleRetry(eventId: string) {
    setError(null);
    setFeedback(null);
    try {
      await apiClient.retryOutboxEvent(eventId);
      setFeedback(`${m.auditDlq.retriedSuccess}: ${eventId}`);
      await loadAll(operationId, correlationId, statusFilter, outboxOffset, auditOffset);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Retry failed");
    }
  }

  function isEventRetryable(ev: OutboxEventResponse): boolean {
    if (ev.status === "FAILED") return true;
    return (
      ev.status === "PUBLISHED" &&
      ev.deliveries.some((d) => d.status === "FAILED" || d.status === "DLQ")
    );
  }

  return (
    <div className="wm-enter space-y-6 sm:space-y-8">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {m.auditDlq.title}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {m.auditDlq.subtitle}
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadAll(operationId, correlationId, statusFilter, outboxOffset, auditOffset)}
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
      {feedback && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {feedback}
        </div>
      )}

      {/* Sync Events Section */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id={outboxHeadingId} className="m-0 text-base font-semibold text-[var(--text-primary)]">
            {m.auditDlq.outboxTab}
          </h2>
          <div className="flex items-center gap-2 text-sm">
            <label htmlFor={statusFilterId} className="text-xs font-medium text-[var(--text-secondary)]">
              {m.auditDlq.statusFilter}:
            </label>
            <select
              id={statusFilterId}
              value={statusFilter}
              onChange={(e) => {
                const val = e.target.value;
                setStatusFilter(val);
                setOutboxOffset(0);
                void loadAll(operationId, correlationId, val, 0, auditOffset);
              }}
              className="wm-input w-auto py-1 px-2.5 text-xs"
            >
              <option value="">{m.auditDlq.allStatuses}</option>
              <option value="PENDING">{statusLabel("PENDING", locale)}</option>
              <option value="PUBLISHED">{statusLabel("PUBLISHED", locale)}</option>
              <option value="FAILED">{statusLabel("FAILED", locale)}</option>
            </select>
          </div>
        </div>

        {/* Native Mobile Card List (< md) for Outbox Events */}
        <div className="space-y-3 md:hidden">
          {outboxEvents.length === 0 ? (
            <div className="wm-card px-4 py-8 text-center text-sm text-[var(--text-secondary)]">
              {loading ? m.common.loading : m.common.noData}
            </div>
          ) : (
            outboxEvents.map((ev) => (
              <article key={`mobile-outbox-${ev.id}`} className="wm-card p-4 space-y-2.5">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="truncate font-mono text-xs font-semibold text-[var(--text-primary)]">
                      {ev.eventType} (v{ev.eventVersion})
                    </div>
                    <div className="mt-0.5 truncate font-mono text-[11px] text-[var(--text-muted)]">
                      {ev.eventId} · {ev.tenantSlug}
                    </div>
                  </div>
                  <span className={`wm-pill shrink-0 ${statusPillClass(ev.status)}`}>
                    <span className={`wm-dot ${statusDotClass(ev.status)}`} aria-hidden="true" />
                    {statusLabel(ev.status, locale)}
                  </span>
                </div>
                <div className="flex flex-wrap items-center gap-2 text-xs text-[var(--text-secondary)]">
                  <span className="tabular-nums">
                    {m.auditDlq.attempts}: <strong className="text-[var(--text-primary)]">{ev.attempts}</strong>
                  </span>
                  {ev.deliveries.map((d) => (
                    <span key={d.id} className={`wm-pill tabular-nums ${statusPillClass(d.status)}`}>
                      <span className={`wm-dot ${statusDotClass(d.status)}`} aria-hidden="true" />
                      {statusLabel(d.status, locale)} ({d.attempts})
                    </span>
                  ))}
                </div>
                {isEventRetryable(ev) && (
                  <button
                    type="button"
                    onClick={() => void handleRetry(ev.eventId)}
                    className="wm-btn-primary w-full text-xs"
                  >
                    {m.auditDlq.retryButton}
                  </button>
                )}
              </article>
            ))
          )}
        </div>

        <div tabIndex={0} role="region" aria-labelledby={outboxHeadingId} className="wm-table-region hidden md:block">
          <table className="min-w-full text-sm">
            <thead className="text-left text-xs font-medium">
              <tr>
                <th scope="col" className="px-4 py-3">{m.auditDlq.eventId}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.eventType}</th>
                <th scope="col" className="px-4 py-3">{m.common.status}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.attempts}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.deliveries}</th>
                <th scope="col" className="px-4 py-3 text-right">{m.common.actions}</th>
              </tr>
            </thead>
            <tbody>
              {outboxEvents.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-8 text-center text-[var(--text-secondary)]">
                    {loading ? m.common.loading : m.common.noData}
                  </td>
                </tr>
              ) : (
                outboxEvents.map((ev) => (
                  <tr key={ev.id}>
                    <th
                      scope="row"
                      className="px-4 py-3 text-left font-mono text-xs font-medium text-[var(--text-primary)]"
                    >
                      {ev.eventId}
                      <div className="font-normal text-[var(--text-muted)]">{ev.tenantSlug}</div>
                    </th>
                    <td className="px-4 py-3 font-mono text-xs text-[var(--text-body)] tabular-nums">
                      {ev.eventType} (v{ev.eventVersion})
                    </td>
                    <td className="px-4 py-3">
                      <span
                        title={ev.status}
                        data-status={ev.status}
                        className={`wm-pill ${statusPillClass(ev.status)}`}
                      >
                        <span className={`wm-dot ${statusDotClass(ev.status)}`} aria-hidden="true" />
                        {statusLabel(ev.status, locale)}
                      </span>
                    </td>
                    <td className="px-4 py-3 text-xs text-[var(--text-body)] tabular-nums">
                      {ev.attempts}
                    </td>
                    <td className="px-4 py-3 text-xs">
                      {ev.deliveries.length === 0 ? (
                        <span className="text-[var(--text-muted)]">—</span>
                      ) : (
                        <div className="flex flex-wrap gap-1.5">
                          {ev.deliveries.map((d) => (
                            <span
                              key={d.id}
                              title={d.status}
                              className={`wm-pill tabular-nums ${statusPillClass(d.status)}`}
                            >
                              <span className={`wm-dot ${statusDotClass(d.status)}`} aria-hidden="true" />
                              {statusLabel(d.status, locale)} ({d.attempts})
                            </span>
                          ))}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-3 text-right">
                      {isEventRetryable(ev) && (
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
        <div className="flex items-center justify-between text-xs text-[var(--text-secondary)]">
          <span className="tabular-nums">
            {locale === "vi"
              ? `Hiển thị ${outboxEvents.length} sự kiện (từ vị trí ${outboxOffset + 1})`
              : `Showing ${outboxEvents.length} events (offset ${outboxOffset})`}
          </span>
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={outboxOffset === 0 || loading}
              onClick={() => {
                const prev = Math.max(0, outboxOffset - PAGE_SIZE);
                setOutboxOffset(prev);
                void loadAll(operationId, correlationId, statusFilter, prev, auditOffset);
              }}
              className="wm-btn-secondary py-1 px-2.5 text-xs"
            >
              {locale === "vi" ? "Trang trước" : "Previous"}
            </button>
            <button
              type="button"
              disabled={outboxEvents.length < PAGE_SIZE || loading}
              onClick={() => {
                const next = outboxOffset + PAGE_SIZE;
                setOutboxOffset(next);
                void loadAll(operationId, correlationId, statusFilter, next, auditOffset);
              }}
              className="wm-btn-secondary py-1 px-2.5 text-xs"
            >
              {locale === "vi" ? "Trang sau" : "Next"}
            </button>
          </div>
        </div>
      </section>

      {/* Activity Logs Section */}
      <section className="space-y-3">
        <div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-end sm:justify-between">
          <h2 id={auditHeadingId} className="m-0 text-base font-semibold text-[var(--text-primary)]">
            {m.auditDlq.auditTab}
          </h2>
          <div role="search" className="w-full sm:w-auto">
            <form onSubmit={handleSearch} className="grid grid-cols-1 gap-2 sm:flex sm:flex-wrap sm:items-end">
              <div>
                <label
                  htmlFor={opInputId}
                  className="mb-1 block text-xs font-medium text-[var(--text-secondary)]"
                >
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
                  className="wm-input w-full sm:w-48 py-1.5 text-xs font-mono"
                />
              </div>
              <div>
                <label
                  htmlFor={corrInputId}
                  className="mb-1 block text-xs font-medium text-[var(--text-secondary)]"
                >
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
                  className="wm-input w-full sm:w-48 py-1.5 text-xs font-mono"
                />
              </div>
              <button type="submit" className="wm-btn-primary w-full sm:w-auto py-1.5 px-3 text-xs">
                <SearchGlassIcon className="h-3.5 w-3.5" />
                {m.auditDlq.searchButton}
              </button>
              <a
                href={apiClient.buildAuditExportUrl({
                  format: "csv",
                  operationId: operationId || undefined,
                  correlationId: correlationId || undefined
                })}
                download
                data-testid="export-audit-csv-btn"
                className="wm-btn-secondary w-full sm:w-auto py-1.5 px-3 text-xs no-underline"
              >
                {locale === "vi" ? "Xuất CSV" : "Export CSV"}
              </a>
              <a
                href={apiClient.buildAuditExportUrl({
                  format: "json",
                  operationId: operationId || undefined,
                  correlationId: correlationId || undefined
                })}
                download
                data-testid="export-audit-json-btn"
                className="wm-btn-secondary w-full sm:w-auto py-1.5 px-3 text-xs no-underline"
              >
                {locale === "vi" ? "Xuất JSON" : "Export JSON"}
              </a>
            </form>
          </div>
        </div>

        {/* Native Mobile Card List (< md) for Audit Logs */}
        <div className="space-y-3 md:hidden">
          {auditLogs.length === 0 ? (
            <div className="wm-card px-4 py-8 text-center text-sm text-[var(--text-secondary)]">
              {loading ? m.common.loading : m.common.noData}
            </div>
          ) : (
            auditLogs.map((log) => (
              <article key={`mobile-log-${log.id}`} className="wm-card p-4 space-y-2">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="truncate text-xs font-semibold text-[var(--text-primary)]">
                      {log.action}
                    </div>
                    <div className="mt-0.5 truncate font-mono text-[11px] text-[var(--text-secondary)]">
                      {log.actorSub}
                    </div>
                  </div>
                  <span className={`wm-pill shrink-0 ${statusPillClass(log.outcome)}`}>
                    <span className={`wm-dot ${statusDotClass(log.outcome)}`} aria-hidden="true" />
                    {statusLabel(log.outcome, locale)}
                  </span>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-1 text-[11px] font-mono text-[var(--text-muted)]">
                  <span className="truncate">
                    {log.targetType ?? "—"} {log.targetId ? `(${log.targetId})` : ""}
                  </span>
                  <span className="tabular-nums">{log.createdAt.slice(0, 19).replace("T", " ")}</span>
                </div>
              </article>
            ))
          )}
        </div>

        <div tabIndex={0} role="region" aria-labelledby={auditHeadingId} className="wm-table-region hidden md:block">
          <table className="min-w-full text-sm">
            <thead className="text-left text-xs font-medium">
              <tr>
                <th scope="col" className="px-4 py-3">{m.auditDlq.timestamp}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.actor}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.action}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.target}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.outcome}</th>
                <th scope="col" className="px-4 py-3">{m.auditDlq.operationIdLabel}</th>
              </tr>
            </thead>
            <tbody className="text-xs">
              {auditLogs.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-8 text-center text-[var(--text-secondary)]">
                    {loading ? m.common.loading : m.common.noData}
                  </td>
                </tr>
              ) : (
                auditLogs.map((log) => (
                  <tr key={log.id}>
                    <td className="px-4 py-3 font-mono text-[var(--text-muted)] tabular-nums">
                      {log.createdAt}
                    </td>
                    <td className="px-4 py-3 font-mono text-[var(--text-body)]">{log.actorSub}</td>
                    <th scope="row" className="px-4 py-3 text-left font-medium text-[var(--text-primary)]">
                      {log.action}
                    </th>
                    <td className="px-4 py-3 font-mono text-[var(--text-body)]">
                      {log.targetType ?? "—"} {log.targetId ? `(${log.targetId})` : ""}
                    </td>
                    <td className="px-4 py-3">
                      <span
                        title={log.outcome}
                        className={`wm-pill ${statusPillClass(log.outcome)}`}
                      >
                        <span className={`wm-dot ${statusDotClass(log.outcome)}`} aria-hidden="true" />
                        {statusLabel(log.outcome, locale)}
                      </span>
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] text-[var(--text-muted)]">
                      <div>{log.operationId ?? "—"}</div>
                      {log.correlationId && <div>{log.correlationId}</div>}
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
        <div className="flex items-center justify-between text-xs text-[var(--text-secondary)]">
          <span className="tabular-nums">
            {locale === "vi"
              ? `Hiển thị ${auditLogs.length} nhật ký (từ vị trí ${auditOffset + 1})`
              : `Showing ${auditLogs.length} audit logs (offset ${auditOffset})`}
          </span>
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={auditOffset === 0 || loading}
              onClick={() => {
                const prev = Math.max(0, auditOffset - PAGE_SIZE);
                setAuditOffset(prev);
                void loadAll(operationId, correlationId, statusFilter, outboxOffset, prev);
              }}
              className="wm-btn-secondary py-1 px-2.5 text-xs"
            >
              {locale === "vi" ? "Trang trước" : "Previous"}
            </button>
            <button
              type="button"
              disabled={auditLogs.length < PAGE_SIZE || loading}
              onClick={() => {
                const next = auditOffset + PAGE_SIZE;
                setAuditOffset(next);
                void loadAll(operationId, correlationId, statusFilter, outboxOffset, next);
              }}
              className="wm-btn-secondary py-1 px-2.5 text-xs"
            >
              {locale === "vi" ? "Trang sau" : "Next"}
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}
