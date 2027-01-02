import type { Locale } from "../i18n/messages";

export type StatusTone = "green" | "red" | "amber" | "blue" | "neutral";

export function statusTone(status: string): StatusTone {
  const normalized = status.toUpperCase();
  if (
    normalized === "ACTIVE" ||
    normalized === "PUBLISHED" ||
    normalized === "PASSED" ||
    normalized === "ACKED" ||
    normalized === "EXECUTED" ||
    normalized === "APPROVED" ||
    normalized === "SUCCESS" ||
    normalized === "PROCESSED"
  ) {
    return "green";
  }
  if (
    normalized === "FAILED" ||
    normalized === "DLQ" ||
    normalized === "REJECTED" ||
    normalized === "DENIED" ||
    normalized === "DELETED" ||
    normalized === "DELETING" ||
    normalized === "DETACHED" ||
    normalized === "DECOMMISSIONED"
  ) {
    return "red";
  }
  if (
    normalized === "PENDING" ||
    normalized === "PENDING_NETWORK" ||
    normalized === "PROVISIONING" ||
    normalized === "STAGED" ||
    normalized === "DECOMMISSIONING" ||
    normalized === "PILOT" ||
    normalized === "DISABLED" ||
    normalized === "EXPIRED"
  ) {
    return "amber";
  }
  if (normalized === "REGISTERED" || normalized === "RETRIED" || normalized === "EXEMPT_NA") {
    return "blue";
  }
  return "neutral";
}

export function statusPillClass(status: string): string {
  return `wm-pill-${statusTone(status)}`;
}

export function statusDotClass(status: string): string {
  return `wm-dot-${statusTone(status)}`;
}

const STATUS_LABELS_VI: Record<string, string> = {
  ACTIVE: "Đang hoạt động",
  PROVISIONING: "Đang khởi tạo",
  DECOMMISSIONING: "Đang ngừng hoạt động",
  DELETED: "Đã xóa",
  FAILED: "Gặp lỗi",
  DRAFT: "Bản nháp",
  PENDING_NETWORK: "Chờ cấu hình mạng",
  REGISTERED: "Đã đăng ký",
  PILOT: "Đang thử nghiệm",
  DETACHED: "Đã ngắt kết nối",
  DISABLED: "Đã tạm khóa",
  DELETING: "Đang xóa",
  PENDING: "Chờ xử lý",
  APPROVED: "Đã duyệt",
  REJECTED: "Đã từ chối",
  EXPIRED: "Hết hạn",
  EXECUTED: "Đã thực hiện",
  PUBLISHED: "Đã gửi đồng bộ",
  ACKED: "Đã xác nhận",
  DLQ: "Lỗi đồng bộ",
  PASSED: "Kết nối tốt",
  EXEMPT_NA: "Không cần kiểm tra",
  STAGED: "Chờ áp dụng",
  ROLLED_BACK: "Đã hoàn tác",
  RETIRED: "Đã thay thế",
  SUCCESS: "Thành công",
  DENIED: "Bị từ chối",
  RETRIED: "Đã gửi lại",
  PROCESSED: "Đã xử lý",
  WITHDRAWN: "Đã thu hồi"
};

const STATUS_LABELS_EN: Record<string, string> = {
  ACTIVE: "Active",
  PROVISIONING: "Setting up",
  DECOMMISSIONING: "Deactivating",
  DELETED: "Deleted",
  FAILED: "Failed",
  DRAFT: "Draft",
  PENDING_NETWORK: "Pending network",
  REGISTERED: "Registered",
  PILOT: "Pilot",
  DETACHED: "Disconnected",
  DISABLED: "Disabled",
  DELETING: "Deleting",
  PENDING: "Pending",
  APPROVED: "Approved",
  REJECTED: "Rejected",
  EXPIRED: "Expired",
  EXECUTED: "Completed",
  PUBLISHED: "Synced",
  ACKED: "Confirmed",
  DLQ: "Sync error",
  PASSED: "Healthy",
  EXEMPT_NA: "Not required",
  STAGED: "Ready to apply",
  ROLLED_BACK: "Reverted",
  RETIRED: "Retired",
  SUCCESS: "Success",
  DENIED: "Denied",
  RETRIED: "Retried",
  PROCESSED: "Processed",
  WITHDRAWN: "Withdrawn"
};

export function statusLabel(status: string, locale: Locale): string {
  const key = status.toUpperCase();
  const dict = locale === "vi" ? STATUS_LABELS_VI : STATUS_LABELS_EN;
  return dict[key] ?? status;
}

export function roleLabel(role: string | null | undefined, locale: Locale): string {
  const key = role ?? "EMPLOYEE";
  if (locale === "vi") {
    switch (key) {
      case "GLOBAL_ADMIN":
        return "Quản trị toàn hệ thống";
      case "SECURITY_APPROVER":
        return "Người phê duyệt";
      case "COMPANY_OWNER":
        return "Chủ doanh nghiệp";
      case "TENANT_ADMIN":
        return "Quản trị đơn vị";
      case "APP_ADMIN":
        return "Admin phần mềm";
      case "EMPLOYEE":
        return "Nhân sự";
      default:
        return key;
    }
  }
  switch (key) {
    case "GLOBAL_ADMIN":
      return "System Admin";
    case "SECURITY_APPROVER":
      return "Security Approver";
    case "COMPANY_OWNER":
      return "Company Owner";
    case "TENANT_ADMIN":
      return "Unit Admin";
    case "APP_ADMIN":
      return "App Admin";
    case "EMPLOYEE":
      return "Employee";
    default:
      return key;
  }
}

export function actionTypeLabel(actionType: string, locale: Locale): string {
  if (locale === "vi") {
    switch (actionType) {
      case "TENANT_CREATE":
        return "Tạo đơn vị mới";
      case "TENANT_DELETE":
        return "Ngừng hoạt động đơn vị";
      case "APP_REGISTER":
        return "Kết nối ứng dụng mới";
      case "APP_IP_CHANGE":
        return "Thay đổi địa chỉ máy chủ";
      case "APP_OFFBOARD":
        return "Ngắt kết nối ứng dụng";
      case "USER_DELETE":
        return "Xóa tài khoản người dùng";
      default:
        return actionType;
    }
  }
  switch (actionType) {
    case "TENANT_CREATE":
      return "Create unit";
    case "TENANT_DELETE":
      return "Deactivate unit";
    case "APP_REGISTER":
      return "Connect new app";
    case "APP_IP_CHANGE":
      return "Update server IP";
    case "APP_OFFBOARD":
      return "Disconnect app";
    case "USER_DELETE":
      return "Delete user account";
    default:
      return actionType;
  }
}

export function isolationModeLabel(mode: string, locale: Locale): string {
  if (locale === "vi") {
    return mode === "PHYSICAL_INSTANCE" ? "Hạ tầng riêng biệt" : "Dùng chung hạ tầng";
  }
  return mode === "PHYSICAL_INSTANCE" ? "Dedicated infrastructure" : "Shared infrastructure";
}
