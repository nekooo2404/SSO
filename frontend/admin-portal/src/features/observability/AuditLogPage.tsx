import { Fragment, type FormEvent, useCallback, useEffect, useMemo, useState } from "react";
import { apiClient } from "../../api/client";
import type { AuditLogResponse } from "../../api/types";
import { RefreshArrowsIcon, SearchGlassIcon } from "../../components/Icons";
import { InspectorSheet } from "../../components/ui/InspectorSheet";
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

  const hasActiveFilter = source !== "ALL" || outcome !== "" || query.trim() !== "";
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
            {isVi ? "Nhật ký hoạt động" : "Activity Log"}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Tự động gộp các lượt đối soát HRM định kỳ thành công để thao tác quản trị và mọi sự cố luôn nổi bật (giờ Việt Nam UTC+7)."
              : "Collapses repetitive automated HRM sync runs while keeping manual admin actions and all failures immediately visible (UTC+7)."}
          </p>
        </div>
        <div className="flex shrink-0 flex-wrap items-center gap-2">
          <a
            href={exportCsvUrl}
            className="wm-btn-secondary h-9 px-3 text-xs no-underline"
          >
            {hasActiveFilter
              ? isVi
                ? "Xuất CSV (theo bộ lọc)"
                : "Export CSV (filtered)"
              : isVi
                ? "Xuất CSV (tất cả)"
                : "Export CSV (all)"}
          </a>
          <a
            href={exportJsonUrl}
            className="wm-btn-secondary h-9 px-3 text-xs no-underline"
          >
            {hasActiveFilter
              ? isVi
                ? "Xuất JSON (theo bộ lọc)"
                : "Export JSON (filtered)"
              : isVi
                ? "Xuất JSON (tất cả)"
                : "Export JSON (all)"}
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
        <select
          aria-label={isVi ? "Loại hoạt động" : "Activity source"}
          value={source}
          onChange={(e) => {
            const val = e.target.value as "ALL" | "MANUAL" | "AUTOMATED";
            setSource(val);
            setOffset(0);
            void load(val, outcome, query, pageSize, 0);
          }}
          className="wm-select h-9 w-auto text-xs"
        >
          <option value="ALL">{isVi ? "Tất cả (Thủ công & Tự động)" : "All (Manual & Automated)"}</option>
          <option value="MANUAL">{isVi ? "Chỉ thao tác quản trị (Thủ công)" : "Manual admin actions only"}</option>
          <option value="AUTOMATED">{isVi ? "Chỉ tác vụ tự động (HRM)" : "Automated HRM runs only"}</option>
        </select>
        <select
          aria-label={isVi ? "Kết quả" : "Outcome"}
          value={outcome}
          onChange={(e) => {
            const val = e.target.value;
            setOutcome(val);
            setOffset(0);
            void load(source, val, query, pageSize, 0);
          }}
          className="wm-select h-9 w-auto text-xs"
        >
          <option value="">{isVi ? "Mọi kết quả" : "All outcomes"}</option>
          <option value="SUCCESS">{isVi ? "Thành công" : "Success"}</option>
          <option value="SUBMITTED">{isVi ? "Đã gửi yêu cầu" : "Submitted"}</option>
          <option value="APPROVED">{isVi ? "Đã phê duyệt" : "Approved"}</option>
          <option value="WITHDRAWN">{isVi ? "Đã rút yêu cầu" : "Withdrawn"}</option>
          <option value="FAILED">{isVi ? "Thất bại" : "Failed"}</option>
          <option value="DENIED">{isVi ? "Bị từ chối quyền" : "Denied"}</option>
        </select>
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
                      <div className="font-mono text-[11px] text-[var(--text-muted)]">
                        {entry.action}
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
          <select
            value={pageSize}
            onChange={(e) => {
              const nextSize = Number(e.target.value) === 25 ? 25 : 50;
              setPageSize(nextSize);
              setOffset(0);
              void load(source, outcome, query, nextSize, 0);
            }}
            className="wm-select h-8 w-auto text-xs"
          >
            <option value={25}>25</option>
            <option value={50}>50</option>
          </select>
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

      {/* Technical Detail Drawer (Raw UTC, full UUIDs, copyable correlationId & JSON) */}
      <InspectorSheet
        open={detailEntry !== null}
        title={detailEntry ? humanizeAuditAction(detailEntry.action, locale) : ""}
        subtitle={
          detailEntry
            ? `${formatVietnamDateTime(detailEntry.createdAt)} (UTC+7) · UTC: ${detailEntry.createdAt}`
            : undefined
        }
        onClose={() => setDetailEntry(null)}
        locale={locale}
      >
        {detailEntry && (
          <div className="space-y-4 text-xs">
            <dl className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3.5">
              <div>
                <dt className="text-[var(--text-muted)]">Action</dt>
                <dd className="m-0 font-mono font-semibold text-[var(--text-primary)]">{detailEntry.action}</dd>
              </div>
              <div>
                <dt className="text-[var(--text-muted)]">Outcome</dt>
                <dd className="m-0 font-mono font-semibold text-[var(--text-primary)]">{detailEntry.outcome}</dd>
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
                <dt className="text-[var(--text-muted)]">Actor</dt>
                <dd className="m-0 font-mono break-all text-[var(--text-primary)]">{detailEntry.actorSub}</dd>
              </div>
              <div>
                <dt className="text-[var(--text-muted)]">Target</dt>
                <dd className="m-0 font-mono break-all text-[var(--text-primary)]">
                  {detailEntry.targetType ? `${detailEntry.targetType}: ` : ""}
                  {detailEntry.targetId ?? "—"}
                </dd>
              </div>
            </dl>
            <div>
              <div className="mb-1.5 font-medium text-[var(--text-secondary)]">Details JSON</div>
              <pre className="m-0 max-h-80 overflow-auto rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3 font-mono text-xs text-[var(--text-body)]">
                {(() => {
                  try {
                    return JSON.stringify(JSON.parse(detailEntry.detailsJson ?? "{}"), null, 2);
                  } catch {
                    return detailEntry.detailsJson ?? "{}";
                  }
                })()}
              </pre>
            </div>
          </div>
        )}
      </InspectorSheet>
    </div>
  );
}
