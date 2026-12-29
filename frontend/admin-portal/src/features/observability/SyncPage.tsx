import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../../api/client";
import type { OutboxEventResponse } from "../../api/types";
import { RefreshArrowsIcon } from "../../components/Icons";
import { StatusBadge } from "../../components/ui/StatusBadge";
import { statusDotClass, statusLabel, statusPillClass } from "../../components/statusStyles";
import { formatVietnamDateTime } from "../../domain/audit";
import { messages, type Locale } from "../../i18n/messages";

interface SyncPageProps {
  locale: Locale;
}

const PAGE_SIZE = 25;

function humanizeEventType(eventType: string, isVi: boolean): string {
  const map: Record<string, [string, string]> = {
    USER_CREATED: ["Tạo mới nhân sự", "User created"],
    USER_UPDATED: ["Cập nhật nhân sự", "User updated"],
    USER_DISABLED: ["Khóa tài khoản", "User disabled"],
    USER_DELETED: ["Xóa tài khoản", "User deleted"],
    ENTITLEMENT_UPDATED: ["Cập nhật phân quyền", "Entitlements updated"],
    SESSION_REVOKED: ["Thu hồi phiên đăng nhập", "Session revoked"]
  };
  const found = map[eventType.toUpperCase()];
  if (found) return isVi ? found[0] : found[1];
  return eventType.replace(/_/g, " ");
}

export function SyncPage({ locale }: SyncPageProps) {
  const isVi = locale === "vi";
  const m = messages[locale];
  const [events, setEvents] = useState<OutboxEventResponse[]>([]);
  const [statusFilter, setStatusFilter] = useState("");
  const [offset, setOffset] = useState(0);
  const [loading, setLoading] = useState(true);
  const [retryingId, setRetryingId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

  const load = useCallback(async (nextStatus = statusFilter, nextOffset = offset) => {
    setLoading(true);
    setError(null);
    try {
      const list = await apiClient.listOutbox({
        status: nextStatus || undefined,
        limit: PAGE_SIZE,
        offset: nextOffset
      });
      setEvents(list);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load sync queue");
    } finally {
      setLoading(false);
    }
  }, [statusFilter, offset]);

  useEffect(() => {
    void load();
  }, [load]);

  function isRetryable(ev: OutboxEventResponse): boolean {
    if (ev.status === "FAILED") return true;
    return (
      ev.status === "PUBLISHED" &&
      ev.deliveries.some((d) => d.status === "FAILED" || d.status === "DLQ")
    );
  }

  async function handleRetry(eventId: string) {
    setRetryingId(eventId);
    setError(null);
    setFeedback(null);
    try {
      await apiClient.retryOutboxEvent(eventId);
      setFeedback(isVi ? `Đã đưa sự kiện ${eventId} vào hàng đợi gửi lại.` : `Re-queued event ${eventId}.`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Retry failed");
    } finally {
      setRetryingId(null);
    }
  }

  return (
    <div className="wm-enter space-y-5">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {isVi ? "Đồng bộ ứng dụng" : "Application Sync"}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Theo dõi trạng thái gửi sự kiện thay đổi tài khoản và phân quyền từ SSO sang các ứng dụng kết nối."
              : "Track identity and entitlement event deliveries from SSO to connected applications."}
          </p>
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <select
            aria-label={isVi ? "Lọc trạng thái đồng bộ" : "Filter sync status"}
            value={statusFilter}
            onChange={(e) => {
              const val = e.target.value;
              setStatusFilter(val);
              setOffset(0);
              void load(val, 0);
            }}
            className="wm-select h-9 w-auto text-xs"
          >
            <option value="">{isVi ? "Tất cả trạng thái" : "All statuses"}</option>
            <option value="PENDING">{statusLabel("PENDING", locale)}</option>
            <option value="PUBLISHED">{statusLabel("PUBLISHED", locale)}</option>
            <option value="FAILED">{statusLabel("FAILED", locale)}</option>
          </select>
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

      <div className="wm-table-region">
        <table className="wm-table w-full text-left text-sm">
          <thead>
            <tr>
              <th>{isVi ? "Thay đổi & Đơn vị" : "Change & Unit"}</th>
              <th>{isVi ? "Thời gian (UTC+7)" : "Time (UTC+7)"}</th>
              <th>{isVi ? "Trạng thái phát" : "Publish status"}</th>
              <th>{isVi ? "Xác nhận từ ứng dụng" : "Application deliveries"}</th>
              <th className="text-right">{isVi ? "Xử lý" : "Action"}</th>
            </tr>
          </thead>
          <tbody>
            {events.length === 0 ? (
              <tr>
                <td colSpan={5} className="py-10 text-center text-sm text-[var(--text-secondary)]">
                  {loading ? m.common.loading : isVi ? "Chưa có sự kiện đồng bộ nào." : m.common.noData}
                </td>
              </tr>
            ) : (
              events.map((ev) => {
                const retryable = isRetryable(ev);
                const visibleDeliveries = ev.deliveries.filter(
                  // Hide confusing zero-attempt PENDING noise unless it is the only delivery
                  (d) => !(d.status === "PENDING" && d.attempts === 0 && ev.deliveries.length > 1)
                );
                return (
                  <tr key={ev.id}>
                    <td>
                      <div className="font-semibold text-[var(--text-primary)]">
                        {humanizeEventType(ev.eventType, isVi)}{" "}
                        <span className="font-normal text-[var(--text-secondary)]">
                          · {ev.tenantSlug}
                        </span>
                      </div>
                      <div className="mt-0.5 font-mono text-[11px] text-[var(--text-muted)]">
                        {ev.eventId}
                      </div>
                    </td>
                    <td className="whitespace-nowrap text-xs text-[var(--text-secondary)] tabular-nums">
                      {formatVietnamDateTime(ev.createdAt)}
                    </td>
                    <td>
                      <span className={`wm-pill ${statusPillClass(ev.status)}`}>
                        <span className={`wm-dot ${statusDotClass(ev.status)}`} aria-hidden="true" />
                        {statusLabel(ev.status, locale)}
                      </span>
                    </td>
                    <td>
                      <div className="flex flex-wrap gap-1.5">
                        {visibleDeliveries.length === 0 ? (
                          <span className="text-xs text-[var(--text-muted)]">
                            {isVi ? "Không có ứng dụng đăng ký nhận" : "No subscribed apps"}
                          </span>
                        ) : (
                          visibleDeliveries.map((d) => {
                            const appName = d.targetAppName ?? d.applicationId.slice(0, 8);
                            const tone =
                              d.status === "ACKED"
                                ? "green"
                                : d.status === "FAILED" || d.status === "DLQ"
                                  ? "red"
                                  : "amber";
                            const stateText =
                              d.status === "ACKED"
                                ? isVi
                                  ? "Đã nhận"
                                  : "Acked"
                                : d.status === "FAILED" || d.status === "DLQ"
                                  ? isVi
                                    ? `Lỗi (${d.attempts})`
                                    : `Failed (${d.attempts})`
                                  : isVi
                                    ? "Đang gửi"
                                    : "Sending";
                            return (
                              <StatusBadge
                                key={d.id}
                                tone={tone}
                                dot
                                label={`${appName}: ${stateText}`}
                              />
                            );
                          })
                        )}
                      </div>
                    </td>
                    <td className="text-right">
                      {retryable ? (
                        <button
                          type="button"
                          disabled={retryingId === ev.eventId}
                          onClick={() => void handleRetry(ev.eventId)}
                          className="wm-btn-primary h-8 px-3 text-xs"
                        >
                          {retryingId === ev.eventId
                            ? isVi
                              ? "Đang gửi lại..."
                              : "Retrying..."
                            : isVi
                              ? "Gửi lại"
                              : "Retry"}
                        </button>
                      ) : (
                        <span className="text-xs text-[var(--text-muted)]">
                          {isVi ? "Không cần xử lý" : "No action needed"}
                        </span>
                      )}
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      <div className="flex items-center justify-between text-xs text-[var(--text-secondary)]">
        <span className="tabular-nums">
          {isVi ? `Đang hiển thị ${events.length} sự kiện` : `Showing ${events.length} event(s)`}
        </span>
        <div className="flex items-center gap-2">
          <button
            type="button"
            disabled={offset === 0 || loading}
            onClick={() => {
              const next = Math.max(0, offset - PAGE_SIZE);
              setOffset(next);
              void load(statusFilter, next);
            }}
            className="wm-btn-secondary h-8 px-3 text-xs"
          >
            {isVi ? "Trang trước" : "Previous"}
          </button>
          <button
            type="button"
            disabled={events.length < PAGE_SIZE || loading}
            onClick={() => {
              const next = offset + PAGE_SIZE;
              setOffset(next);
              void load(statusFilter, next);
            }}
            className="wm-btn-secondary h-8 px-3 text-xs"
          >
            {isVi ? "Trang sau" : "Next"}
          </button>
        </div>
      </div>
    </div>
  );
}
