import type { AuditLogResponse } from "../api/types";
import type { Locale } from "../i18n/messages";

export type AuditDisplayRow =
  | {
      kind: "entry";
      key: string;
      entry: AuditLogResponse;
    }
  | {
      kind: "collapsed-run";
      key: string;
      action: string;
      outcome: string;
      count: number;
      latestAt: string;
      earliestAt: string;
      entries: AuditLogResponse[];
    };

const AUTOMATED_ACTIONS = new Set([
  "HRM_RECONCILE_RUN",
  "HRM_SYNC_RUN",
  "HRM_SYNC_POLL",
  "HRM_RECONCILE"
]);

const FAILURE_OUTCOMES = new Set(["FAILED", "ERROR", "DENIED", "REJECTED", "EXPIRED"]);

export function isAutomatedAuditEntry(entry: AuditLogResponse): boolean {
  const actionUpper = (entry.action ?? "").toUpperCase();
  const actorUpper = (entry.actorIss ?? "").toUpperCase();
  return (
    AUTOMATED_ACTIONS.has(actionUpper) ||
    actionUpper.startsWith("HRM_RECONCILE") ||
    actorUpper.startsWith("SYSTEM:")
  );
}

export function isFailureOutcome(outcome: string | null | undefined): boolean {
  return FAILURE_OUTCOMES.has((outcome ?? "").trim().toUpperCase());
}

/**
 * Collapses consecutive identical automated HRM sync successes into an expandable summary row.
 * NEVER merges failed/denied/error entries or manual admin actions.
 */
export function collapseAuditEntries(logs: AuditLogResponse[]): AuditDisplayRow[] {
  const rows: AuditDisplayRow[] = [];
  let i = 0;

  while (i < logs.length) {
    const current = logs[i];
    const collapsible = isAutomatedAuditEntry(current) && !isFailureOutcome(current.outcome);

    if (!collapsible) {
      rows.push({ kind: "entry", key: current.id, entry: current });
      i += 1;
      continue;
    }

    const group: AuditLogResponse[] = [current];
    let j = i + 1;
    while (j < logs.length) {
      const next = logs[j];
      const sameGroup =
        isAutomatedAuditEntry(next) &&
        !isFailureOutcome(next.outcome) &&
        next.action === current.action &&
        next.outcome === current.outcome &&
        (next.tenantId ?? "") === (current.tenantId ?? "");
      if (!sameGroup) break;
      group.push(next);
      j += 1;
    }

    if (group.length >= 2) {
      rows.push({
        kind: "collapsed-run",
        key: `group-${current.id}-${group.length}`,
        action: current.action,
        outcome: current.outcome,
        count: group.length,
        latestAt: group[0].createdAt,
        earliestAt: group[group.length - 1].createdAt,
        entries: group
      });
    } else {
      rows.push({ kind: "entry", key: current.id, entry: current });
    }
    i = j;
  }

  return rows;
}

const VIETNAM_OFFSET_MS = 7 * 60 * 60 * 1000;

function pad2(n: number): string {
  return String(n).padStart(2, "0");
}

export function formatVietnamDateTime(iso: string | null | undefined): string {
  if (!iso) return "—";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "—";
  const vn = new Date(date.getTime() + VIETNAM_OFFSET_MS);
  return `${pad2(vn.getUTCDate())}/${pad2(vn.getUTCMonth() + 1)}/${vn.getUTCFullYear()} ${pad2(
    vn.getUTCHours()
  )}:${pad2(vn.getUTCMinutes())}`;
}

export function formatVietnamDate(iso: string | null | undefined): string {
  if (!iso) return "—";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "—";
  const vn = new Date(date.getTime() + VIETNAM_OFFSET_MS);
  return `${pad2(vn.getUTCDate())}/${pad2(vn.getUTCMonth() + 1)}/${vn.getUTCFullYear()}`;
}

export function formatVietnamTime(iso: string | null | undefined): string {
  if (!iso) return "—";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "—";
  const vn = new Date(date.getTime() + VIETNAM_OFFSET_MS);
  return `${pad2(vn.getUTCHours())}:${pad2(vn.getUTCMinutes())}`;
}

export function humanizeAuditAction(action: string, locale: Locale): string {
  const isVi = locale === "vi";
  const map: Record<string, [string, string]> = {
    USER_DELETE: ["Yêu cầu xóa tài khoản", "Account deletion request"],
    TENANT_CREATE: ["Khởi tạo đơn vị", "Create unit"],
    TENANT_DELETE: ["Ngừng hoạt động đơn vị", "Decommission unit"],
    APP_REGISTER: ["Đăng ký ứng dụng", "Register application"],
    APP_IP_CHANGE: ["Đổi IP/CIDR ứng dụng", "Change application IP/CIDR"],
    APP_OFFBOARD: ["Ngắt kết nối ứng dụng", "Offboard application"],
    HRM_RECONCILE_RUN: ["Đối soát nhân sự HRM", "HRM directory reconciliation"],
    HRM_CONFIG_UPSERT: ["Cập nhật cấu hình HRM", "Update HRM configuration"],
    HRM_HMAC_ROTATE: ["Xoay khóa bí mật HRM", "Rotate HRM HMAC secret"],
    SILO_BOOTSTRAP: ["Cập nhật kết nối Silo", "Update Silo configuration"],
    SILO_HMAC_ROTATE: ["Xoay khóa bí mật Silo", "Rotate Silo HMAC secret"],
    SELF_SESSION_REVOKE: ["Đăng xuất thiết bị cá nhân", "Revoke personal session"],
    SELF_SESSION_REVOKE_OTHERS: ["Đăng xuất các phiên khác", "Sign out other sessions"],
    SELF_SESSION_REVOKE_ALL: ["Đăng xuất mọi thiết bị", "Sign out all devices"],
    AUDIT_LOG_EXPORT: ["Xuất nhật ký hoạt động", "Export activity log"],
    OUTBOX_RETRY: ["Gửi lại sự kiện đồng bộ", "Retry sync event"]
  };
  const found = map[action.toUpperCase()];
  if (found) return isVi ? found[0] : found[1];
  return action.replace(/_/g, " ");
}

export function humanizeAuditOutcome(outcome: string, locale: Locale): string {
  const isVi = locale === "vi";
  const map: Record<string, [string, string]> = {
    SUBMITTED: ["Đã gửi yêu cầu", "Request submitted"],
    APPROVED: ["Đã phê duyệt", "Approved"],
    EXECUTED: ["Đã thực thi", "Executed"],
    REJECTED: ["Đã từ chối", "Rejected"],
    WITHDRAWN: ["Đã rút yêu cầu", "Withdrawn"],
    SUCCESS: ["Thành công", "Success"],
    FAILED: ["Thất bại", "Failed"],
    DENIED: ["Bị từ chối quyền", "Denied"],
    REVOKED: ["Đã thu hồi", "Revoked"],
    RETRIED: ["Đã gửi lại", "Retried"],
    EXPORTED: ["Đã xuất tệp", "Exported"]
  };
  const found = map[outcome.toUpperCase()];
  if (found) return isVi ? found[0] : found[1];
  return outcome;
}
