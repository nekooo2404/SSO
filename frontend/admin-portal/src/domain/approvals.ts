import type { AdminMeResponse, ApprovalRequestResponse } from "../api/types";
import type { Locale } from "../i18n/messages";

export interface PartitionedApprovals {
  needsMyApproval: ApprovalRequestResponse[];
  submittedByMe: ApprovalRequestResponse[];
  decided: ApprovalRequestResponse[];
}

export interface ApprovalHumanSummary {
  targetHeadline: string;
  targetEmail: string | null;
  unitLabel: string | null;
  requesterLabel: string;
  approverLabel: string | null;
  executionStateNote: string;
  actionTitle: string;
  confirmApproveLabel: string;
  isSelfRequest: boolean;
  canApprove: boolean;
  canReject: boolean;
  canWithdraw: boolean;
}

function parseJsonSafe(raw: string | null | undefined): Record<string, unknown> {
  if (!raw) return {};
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === "object" ? (parsed as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}

function textField(obj: Record<string, unknown>, ...keys: string[]): string | null {
  for (const key of keys) {
    const val = obj[key];
    if (typeof val === "string" && val.trim() !== "") {
      return val.trim();
    }
  }
  return null;
}

export function isRequesterViewer(
  req: ApprovalRequestResponse,
  currentUser: AdminMeResponse | null
): boolean {
  if (typeof req.selfRequest === "boolean") {
    return req.selfRequest;
  }
  if (!currentUser) {
    return false;
  }
  return (
    req.requesterSub === currentUser.subject &&
    (!req.requesterIss || req.requesterIss === currentUser.issuer)
  );
}

export function partitionApprovals(
  items: ApprovalRequestResponse[],
  currentUser: AdminMeResponse | null
): PartitionedApprovals {
  const needsMyApproval: ApprovalRequestResponse[] = [];
  const submittedByMe: ApprovalRequestResponse[] = [];
  const decided: ApprovalRequestResponse[] = [];

  for (const item of items) {
    if (item.status !== "PENDING") {
      decided.push(item);
      continue;
    }
    if (isRequesterViewer(item, currentUser)) {
      submittedByMe.push(item);
    } else {
      needsMyApproval.push(item);
    }
  }

  return { needsMyApproval, submittedByMe, decided };
}

export function summarizeApproval(
  req: ApprovalRequestResponse,
  locale: Locale,
  currentUser?: AdminMeResponse | null
): ApprovalHumanSummary {
  const isVi = locale === "vi";
  const payload = parseJsonSafe(req.payloadJson);
  const name =
    req.targetDisplayName ??
    textField(payload, "fullName", "displayName", "clientId", "slug", "email") ??
    req.targetId ??
    req.operationId;
  const code = req.targetEmployeeCode ?? textField(payload, "employeeCode", "code");
  const email = req.targetEmail ?? textField(payload, "email");
  const unitLabel = req.tenantDisplayName ?? req.tenantSlug ?? textField(payload, "tenantDisplayName", "slug");
  const targetHeadline = code && !name.includes(code) ? `${name} · ${code}` : name;

  const isSelf = isRequesterViewer(req, currentUser ?? null);
  const isPending = req.status === "PENDING";
  const canApprove = typeof req.canApprove === "boolean" ? req.canApprove : isPending && !isSelf;
  const canReject = typeof req.canReject === "boolean" ? req.canReject : canApprove;
  const canWithdraw = typeof req.canWithdraw === "boolean" ? req.canWithdraw : isPending && isSelf;

  const actionTitleMap: Record<string, [string, string]> = {
    USER_DELETE: ["Yêu cầu xóa tài khoản SSO", "SSO Account Deletion Request"],
    TENANT_CREATE: ["Yêu cầu khởi tạo đơn vị", "Unit Provisioning Request"],
    TENANT_DELETE: ["Yêu cầu ngừng hoạt động đơn vị", "Unit Decommission Request"],
    APP_REGISTER: ["Yêu cầu đăng ký ứng dụng", "Application Registration Request"],
    APP_IP_CHANGE: ["Yêu cầu thay đổi IP/CIDR ứng dụng", "Application IP/CIDR Change Request"],
    APP_OFFBOARD: ["Yêu cầu ngắt kết nối ứng dụng", "Application Offboard Request"]
  };
  const [viTitle, enTitle] = actionTitleMap[req.actionType] ?? [req.actionType, req.actionType];

  const confirmApproveMap: Record<string, [string, string]> = {
    USER_DELETE: ["Phê duyệt yêu cầu xóa", "Approve account deletion"],
    TENANT_CREATE: ["Phê duyệt tạo đơn vị", "Approve unit creation"],
    TENANT_DELETE: ["Phê duyệt ngừng đơn vị", "Approve unit decommission"],
    APP_REGISTER: ["Phê duyệt đăng ký ứng dụng", "Approve app registration"],
    APP_IP_CHANGE: ["Phê duyệt thay đổi IP", "Approve IP change"],
    APP_OFFBOARD: ["Phê duyệt ngắt kết nối", "Approve app offboard"]
  };
  const [viConfirm, enConfirm] = confirmApproveMap[req.actionType] ?? [
    "Phê duyệt yêu cầu",
    "Approve request"
  ];

  const executionStateNote = (() => {
    if (req.status === "PENDING") {
      if (req.actionType === "USER_DELETE") {
        return isVi ? "Chưa xóa tài khoản — đang chờ phê duyệt" : "Account not deleted yet — awaiting approval";
      }
      return isVi ? "Chưa thực thi thay đổi — đang chờ phê duyệt" : "Change not applied yet — awaiting approval";
    }
    if (req.status === "WITHDRAWN") {
      return isVi ? "Người gửi đã rút yêu cầu — không có thay đổi nào được áp dụng" : "Withdrawn by requester — no changes applied";
    }
    if (req.status === "REJECTED") {
      return isVi ? "Đã từ chối — không có thay đổi nào được áp dụng" : "Rejected — no changes applied";
    }
    if (req.status === "EXECUTED" || req.status === "APPROVED") {
      return isVi ? "Đã phê duyệt và thực thi thành công" : "Approved and executed";
    }
    if (req.status === "EXPIRED") {
      return isVi ? "Yêu cầu đã hết hạn xử lý" : "Request expired before decision";
    }
    return isVi ? "Thực thi thất bại — cần kiểm tra nhật ký" : "Execution failed — inspect audit log";
  })();

  return {
    targetHeadline,
    targetEmail: email,
    unitLabel,
    requesterLabel: req.requesterDisplayName ?? req.requesterSub,
    approverLabel: req.approverDisplayName ?? req.approverSub,
    executionStateNote,
    actionTitle: isVi ? viTitle : enTitle,
    confirmApproveLabel: isVi ? viConfirm : enConfirm,
    isSelfRequest: isSelf,
    canApprove,
    canReject,
    canWithdraw
  };
}
