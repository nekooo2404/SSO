import { Fragment, type FormEvent, useCallback, useEffect, useMemo, useState } from "react";
import { apiClient } from "../../api/client";
import type { AuditLogResponse } from "../../api/types";
import { RefreshArrowsIcon, SearchGlassIcon } from "../../components/Icons";
import { InspectorSheet } from "../../components/ui/InspectorSheet";
import { SelectMenu } from "../../components/ui/SelectMenu";
import { StatusBadge } from "../../components/ui/StatusBadge";
import {
  collapseAuditEntries,
  formatVietnamDateTime,
  humanizeAuditAction,
  humanizeAuditOutcome,
  isFailureOutcome
} from "../../domain/audit";
import { messages, type Locale } from "../../i18n/messages";

interface AuditLogPageProps {
  locale: Locale;
}

export function AuditLogPage({ locale }: AuditLogPageProps) {
  const isVi = locale === "vi";
  const m = messages[locale];

  const [logs, setLogs] = useState<AuditLogResponse[]>([]);
  const [source, setSource] = useState<"ALL" | "MANUAL" | "AUTOMATED">("ALL");
  const [outcome, setOutcome] = useState("");
  const [query, setQuery] = useState("");
  const [pageSize, setPageSize] = useState<25 | 50>(50);
  const [offset, setOffset] = useState(0);
  const [expandedGroups, setExpandedGroups] = useState<Record<string, boolean>>({});
  const [detailEntry, setDetailEntry] = useState<AuditLogResponse | null>(null);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(
    async (
      nextSource = source,
      nextOutcome = outcome,
      nextQuery = query,
      nextLimit = pageSize,
      nextOffset = offset
    ) => {
      setLoading(true);
      setError(null);
      try {
        const res = await apiClient.listAuditLogs({
          source: nextSource,
          outcome: nextOutcome || undefined,
          q: nextQuery.trim() || undefined,
          limit: nextLimit,
          offset: nextOffset
        });
        setLogs(res);
      } catch (err) {
        setError(err instanceof Error ? err.message : "Failed to load activity log");
      } finally {
        setLoading(false);
      }
    },
    [source, outcome, query, pageSize, offset]
  );

  useEffect(() => {
    void load();
  }, [load]);

  const rows = useMemo(() => collapseAuditEntries(logs), [logs]);

  const exportCsvUrl = apiClient.buildAuditExportUrl({
    format: "csv",
    source,
    outcome: outcome || undefined,
    q: query.trim() || undefined
  });
  const exportJsonUrl = apiClient.buildAuditExportUrl({
    format: "json",
    source,
    outcome: outcome || undefined,
    q: query.trim() || undefined
  });

  function handleSearchSubmit(e: FormEvent) {
    e.preventDefault();
    setOffset(0);
    void load(source, outcome, query, pageSize, 0);
  }

  return (
    <div className="wm-enter space-y-5">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {isVi ? "Nhật ký" : "Activity"}
          </h1>
        </div>
        <div className="flex shrink-0 flex-wrap items-center gap-2">
          <a
            href={exportCsvUrl}
            className="wm-btn-secondary h-9 px-3 text-xs no-underline"
          >
            {isVi ? "Xuất CSV" : "CSV"}
          </a>
          <a
            href={exportJsonUrl}
            className="wm-btn-secondary h-9 px-3 text-xs no-underline"
          >
            {isVi ? "Xuất JSON" : "JSON"}
          </a>
          <button
            type="button"
            onClick={() => void load()}
            className="wm-btn-secondary h-9 px-3 text-xs"
          >
            <RefreshArrowsIcon className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
            <span className="hidden sm:inline">{m.common.refresh}</span>
          </button>
        </div>
      </div>

      {/* Filter toolbar */}
      <form onSubmit={handleSearchSubmit} className="wm-card p-3.5 flex flex-wrap items-center gap-2.5">
        <div className="relative flex-1 min-w-[14rem]">
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={
              isVi
                ? "Tìm theo người thực hiện, hành động, đối tượng hoặc mã thao tác..."
                : "Search actor, action, target, or operation ID..."
            }
            className="wm-input h-9 text-xs"
          />
        </div>
        <SelectMenu
          ariaLabel={isVi ? "Loại hoạt động" : "Activity source"}
          value={source}
          onChange={(val) => {
            const next = val as "ALL" | "MANUAL" | "AUTOMATED";
            setSource(next);
            setOffset(0);
            void load(next, outcome, query, pageSize, 0);
          }}
          options={[
            { value: "ALL", label: isVi ? "Tất cả" : "All" },
            { value: "MANUAL", label: isVi ? "Thao tác quản trị" : "Admin actions" },
            { value: "AUTOMATED", label: isVi ? "Tự động (HRM)" : "Automated (HRM)" }
          ]}
          className="h-9 !w-auto min-w-[9rem] text-xs"
        />
        <SelectMenu
          ariaLabel={isVi ? "Kết quả" : "Outcome"}
          value={outcome}
          onChange={(val) => {
            setOutcome(val);
            setOffset(0);
            void load(source, val, query, pageSize, 0);
          }}
          options={[
            { value: "", label: isVi ? "Mọi kết quả" : "All outcomes" },
            { value: "SUCCESS", label: isVi ? "Thành công" : "Success" },
            { value: "SUBMITTED", label: isVi ? "Đã gửi yêu cầu" : "Submitted" },
            { value: "APPROVED", label: isVi ? "Đã phê duyệt" : "Approved" },
            { value: "WITHDRAWN", label: isVi ? "Đã rút yêu cầu" : "Withdrawn" },
            { value: "FAILED", label: isVi ? "Thất bại" : "Failed" },
            { value: "DENIED", label: isVi ? "Bị từ chối quyền" : "Denied" }
          ]}
          className="h-9 !w-auto min-w-[9rem] text-xs"
        />
        <button type="submit" className="wm-btn-primary h-9 px-3.5 text-xs">
          <SearchGlassIcon className="h-3.5 w-3.5" />
          <span>{isVi ? "Lọc" : "Filter"}</span>
        </button>
      </form>

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}

      <div className="wm-table-region">
        <table className="wm-table w-full text-left text-sm">
          <thead>
            <tr>
              <th>{isVi ? "Thời gian (UTC+7)" : "Time (UTC+7)"}</th>
              <th>{isVi ? "Hành động" : "Action"}</th>
              <th>{isVi ? "Kết quả" : "Outcome"}</th>
              <th>{isVi ? "Người thực hiện" : "Actor"}</th>
              <th>{isVi ? "Đối tượng" : "Target"}</th>
              <th className="text-right">{isVi ? "Chi tiết" : "Details"}</th>
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 ? (
              <tr>
                <td colSpan={6} className="py-10 text-center text-sm text-[var(--text-secondary)]">
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              rows.map((row) => {
                if (row.kind === "collapsed-run") {
                  const expanded = Boolean(expandedGroups[row.key]);
                  return (
                    <Fragment key={row.key}>
                      <tr className="bg-[var(--surface-inset)]/60">
                        <td className="whitespace-nowrap text-xs text-[var(--text-secondary)] tabular-nums">
                          {formatVietnamDateTime(row.latestAt)}
                        </td>
                        <td className="font-medium text-[var(--text-secondary)]">
                          {humanizeAuditAction(row.action, locale)} ({row.count})
                        </td>
                        <td>
                          <StatusBadge tone="neutral" label={humanizeAuditOutcome(row.outcome, locale)} />
                        </td>
                        <td className="text-xs text-[var(--text-muted)]">
                          {isVi ? "Tác vụ tự động" : "Automated scheduler"}
                        </td>
                        <td className="text-xs text-[var(--text-muted)]">
                          {isVi ? `${row.count} lượt liên tiếp không lỗi` : `${row.count} consecutive clean runs`}
                        </td>
                        <td className="text-right">
                          <button
                            type="button"
                            onClick={() =>
                              setExpandedGroups((prev) => ({ ...prev, [row.key]: !expanded }))
                            }
                            className="wm-btn-secondary h-7 px-2.5 text-xs"
                          >
                            {expanded ? (isVi ? "Thu gọn" : "Collapse") : isVi ? "Mở rộng" : "Expand"}
                          </button>
                        </td>
                      </tr>
                      {expanded &&
                        row.entries.map((sub) => (
                          <tr key={sub.id} className="text-xs opacity-85">
                            <td className="pl-6 whitespace-nowrap tabular-nums text-[var(--text-muted)]">
                              {formatVietnamDateTime(sub.createdAt)}
                            </td>
                            <td>{humanizeAuditAction(sub.action, locale)}</td>
                            <td>
                              <StatusBadge tone="neutral" label={humanizeAuditOutcome(sub.outcome, locale)} />
                            </td>
                            <td className="font-mono">{sub.actorSub}</td>
                            <td className="font-mono">{sub.targetId ?? "—"}</td>
                            <td className="text-right">
                              <button
                                type="button"
                                onClick={() => setDetailEntry(sub)}
                                className="wm-btn-secondary h-7 px-2 text-xs"
                              >
                                {isVi ? "Xem" : "Inspect"}
                              </button>
                            </td>
                          </tr>
                        ))}
                    </Fragment>
                  );
                }

                const entry = row.entry;
                const failed = isFailureOutcome(entry.outcome);
                const outcomeTone = failed
                  ? "red"
                  : entry.outcome === "SUBMITTED"
                    ? "amber"
                    : "green";

                return (
                  <tr key={row.key}>
                    <td className="whitespace-nowrap text-xs text-[var(--text-secondary)] tabular-nums">
                      {formatVietnamDateTime(entry.createdAt)}
                    </td>
                    <td>
                      <div className="font-semibold text-[var(--text-primary)]">
                        {humanizeAuditAction(entry.action, locale)}
                      </div>
                    </td>
                    <td>
                      <StatusBadge
                        tone={outcomeTone}
                        dot
                        label={humanizeAuditOutcome(entry.outcome, locale)}
                      />
                    </td>
                    <td className="text-xs text-[var(--text-primary)]">
                      {entry.actorDisplayName ?? entry.actorSub}
                    </td>
                    <td className="font-mono text-xs text-[var(--text-secondary)]">
                      {entry.targetId ?? "—"}
                    </td>
                    <td className="text-right">
                      <button
                        type="button"
                        onClick={() => setDetailEntry(entry)}
                        className="wm-btn-secondary h-8 px-2.5 text-xs"
                      >
                        {isVi ? "Chi tiết" : "Inspect"}
                      </button>
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      {/* Pagination & page size selector */}
      <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-[var(--text-secondary)]">
        <div className="flex items-center gap-2">
          <span>{isVi ? "Số dòng mỗi trang:" : "Rows per page:"}</span>
          <SelectMenu
            ariaLabel={isVi ? "Số dòng mỗi trang" : "Rows per page"}
            value={String(pageSize)}
            onChange={(val) => {
              const nextSize = Number(val) === 25 ? 25 : 50;
              setPageSize(nextSize);
              setOffset(0);
              void load(source, outcome, query, nextSize, 0);
            }}
            options={[
              { value: "25", label: "25" },
              { value: "50", label: "50" }
            ]}
            className="h-8 !w-auto min-w-[4.5rem] text-xs"
          />
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            disabled={offset === 0 || loading}
            onClick={() => {
              const next = Math.max(0, offset - pageSize);
              setOffset(next);
              void load(source, outcome, query, pageSize, next);
            }}
            className="wm-btn-secondary h-8 px-3 text-xs"
          >
            {isVi ? "Trang trước" : "Previous"}
          </button>
          <button
            type="button"
            disabled={logs.length < pageSize || loading}
            onClick={() => {
              const next = offset + pageSize;
              setOffset(next);
              void load(source, outcome, query, pageSize, next);
            }}
            className="wm-btn-secondary h-8 px-3 text-xs"
          >
            {isVi ? "Trang sau" : "Next"}
          </button>
        </div>
      </div>

      <InspectorSheet
        open={detailEntry !== null}
        title={detailEntry ? humanizeAuditAction(detailEntry.action, locale) : ""}
        subtitle={
          detailEntry ? formatVietnamDateTime(detailEntry.createdAt) : undefined
        }
        onClose={() => setDetailEntry(null)}
        locale={locale}
      >
        {detailEntry && (
          <div className="space-y-4 text-xs">
            <dl className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3.5">
              <div>
                <dt className="text-[var(--text-muted)]">{isVi ? "Hành động" : "Action"}</dt>
                <dd className="m-0 font-semibold text-[var(--text-primary)]">
                  {humanizeAuditAction(detailEntry.action, locale)}
                </dd>
              </div>
              <div>
                <dt className="text-[var(--text-muted)]">{isVi ? "Kết quả" : "Outcome"}</dt>
                <dd className="m-0 font-semibold text-[var(--text-primary)]">
                  {humanizeAuditOutcome(detailEntry.outcome, locale)}
                </dd>
              </div>
              <div>
                <dt className="text-[var(--text-muted)]">{isVi ? "Người thực hiện" : "Actor"}</dt>
                <dd className="m-0 break-all text-[var(--text-primary)]">
                  {detailEntry.actorDisplayName ?? detailEntry.actorSub}
                </dd>
              </div>
              <div>
                <dt className="text-[var(--text-muted)]">{isVi ? "Đối tượng" : "Target"}</dt>
                <dd className="m-0 font-mono break-all text-[var(--text-primary)]">
                  {detailEntry.targetId ?? "—"}
                </dd>
              </div>
            </dl>

            <details className="qts-details">
              <summary>{isVi ? "Thông tin kỹ thuật" : "Technical details"}</summary>
              <div className="space-y-3">
                <dl className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                  <div>
                    <dt className="text-[var(--text-muted)]">Action code</dt>
                    <dd className="m-0 font-mono text-[var(--text-primary)]">{detailEntry.action}</dd>
                  </div>
                  <div>
                    <dt className="text-[var(--text-muted)]">Operation ID</dt>
                    <dd className="m-0 font-mono break-all text-[var(--text-primary)]">{detailEntry.operationId ?? "—"}</dd>
                  </div>
                  <div>
                    <dt className="text-[var(--text-muted)]">Correlation ID</dt>
                    <dd className="m-0 font-mono break-all text-[var(--text-primary)]">{detailEntry.correlationId ?? "—"}</dd>
                  </div>
                  <div>
                    <dt className="text-[var(--text-muted)]">UTC</dt>
                    <dd className="m-0 font-mono text-[var(--text-primary)]">{detailEntry.createdAt}</dd>
                  </div>
                </dl>
                <pre className="m-0 max-h-72 overflow-auto rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-card)] p-3 font-mono text-xs text-[var(--text-body)]">
                  {(() => {
                    try {
                      return JSON.stringify(JSON.parse(detailEntry.detailsJson ?? "{}"), null, 2);
                    } catch {
                      return detailEntry.detailsJson ?? "{}";
                    }
                  })()}
                </pre>
              </div>
            </details>
          </div>
        )}
      </InspectorSheet>
    </div>
  );
}
