import { ModalDialog } from "../ModalDialog";
import type { NavSection } from "../../domain/navigation";
import type { Locale } from "../../i18n/messages";

interface QuickHelpDialogProps {
  open: boolean;
  section: NavSection;
  sectionLabel: string;
  locale: Locale;
  onClose: () => void;
  onOpenTrust: () => void;
}

export function QuickHelpDialog({
  open,
  section,
  sectionLabel,
  locale,
  onClose,
  onOpenTrust
}: QuickHelpDialogProps) {
  const isVi = locale === "vi";

  const items: Array<{ task: string; steps: string }> = (() => {
    switch (section) {
      case "dashboard":
        return isVi
          ? [
              {
                task: "Xử lý yêu cầu đang chờ duyệt",
                steps: "Xem mục 'Cần tôi duyệt' ở đầu trang và bấm nút duyệt để kiểm tra đối tượng và tác động trước khi xác nhận."
              },
              {
                task: "Theo dõi yêu cầu bạn đã gửi",
                steps: "Mục 'Tôi đã gửi' hiển thị các yêu cầu đang chờ quản trị viên thứ hai xử lý; bạn có thể rút yêu cầu nếu gửi nhầm."
              }
            ]
          : [
              {
                task: "Review pending requests",
                steps: "Check 'Needs my review' at the top and inspect impact before approving or rejecting."
              }
            ];
      case "tenants":
      case "my-unit":
      case "unit-detail":
        return isVi
          ? [
              {
                task: "Cấp gói phần mềm hoặc chỉnh quyền cho cả đơn vị",
                steps: "Vào Chi tiết đơn vị → tab 'Gói phần mềm & Thương mại' → bấm 'Cấu hình quyền đơn vị' để mở bảng chỉnh quyền bên phải."
              },
              {
                task: "Đổi logo, màu hoặc bật bắt buộc MFA",
                steps: "Vào tab 'Thương hiệu & Bảo mật MFA' — hai phần này tách riêng và lưu độc lập."
              },
              {
                task: "Xoay khóa HMAC đồng bộ HRM/Silo",
                steps: "Vào tab 'Đồng bộ HRM & Silo', kéo xuống khối 'Xoay khóa ký HMAC' riêng biệt và chạy Kiểm tra kết nối ngay sau khi cập nhật khóa mới."
              }
            ]
          : [
              {
                task: "Manage unit packages & branding",
                steps: "Open Unit Detail tabs for Packages, Branding & MFA (saved independently), and HRM/Silo Integrations."
              }
            ];
      case "users":
        return isVi
          ? [
              {
                task: "Phân quyền ứng dụng cho 1 nhân sự",
                steps: "Bấm nút 'Phân quyền' ở dòng nhân sự để mở bảng quyền cá nhân bên phải và xem tóm tắt thay đổi trước khi lưu."
              },
              {
                task: "Cấp mật khẩu tạm hoặc khóa đăng nhập",
                steps: "Bấm menu '•••' ở cuối dòng nhân sự để đặt mật khẩu tạm, buộc đăng xuất, khóa/mở hoặc gửi yêu cầu xóa 4 mắt."
              }
            ]
          : [
              {
                task: "Assign personal permissions",
                steps: "Click 'Permissions' on a person's row to open the personal inspector sheet."
              }
            ];
      case "approvals":
        return isVi
          ? [
              {
                task: "Duyệt hoặc từ chối yêu cầu của người khác",
                steps: "Mở tab 'Cần tôi duyệt'. Khi Từ chối cần nhập lý do cụ thể; khi Duyệt hệ thống hiển thị hộp xác nhận tác động lần cuối."
              },
              {
                task: "Hủy yêu cầu bạn lỡ gửi nhầm",
                steps: "Mở tab 'Tôi đã gửi' và bấm 'Rút yêu cầu' khi yêu cầu vẫn đang chờ duyệt."
              }
            ]
          : [
              {
                task: "Approve, reject, or withdraw requests",
                steps: "Review peer requests under 'Needs my review', or withdraw your own pending requests under 'Submitted by me'."
              }
            ];
      case "sync":
      case "audit":
        return isVi
          ? [
              {
                task: "Tìm nhanh thao tác quản trị trong Nhật ký",
                steps: "Chọn bộ lọc 'Chỉ thao tác quản trị (Thủ công)' để ẩn toàn bộ lượt đối soát HRM định kỳ."
              },
              {
                task: "Xử lý sự kiện đồng bộ lỗi",
                steps: "Mở mục 'Đồng bộ', lọc trạng thái 'Thất bại' và bấm 'Gửi lại' cho sự kiện bị lỗi."
              }
            ]
          : [
              {
                task: "Filter manual admin actions & retry failed syncs",
                steps: "Use 'Manual admin actions only' in Activity Log, or filter Failed events in Application Sync."
              }
            ];
      case "security":
        return isVi
          ? [
              {
                task: "Đăng xuất thiết bị lạ nhưng vẫn giữ máy đang dùng",
                steps: "Bấm 'Đăng xuất các phiên khác' để thu hồi mọi trình duyệt khác mà không bị văng khỏi phiên hiện tại."
              },
              {
                task: "Bật Passkey (Windows Hello / Touch ID)",
                steps: "Bấm 'Thiết lập Passkey' để đăng ký trực tiếp bằng vân tay hoặc khuôn mặt của thiết bị."
              }
            ]
          : [
              {
                task: "Sign out other devices safely",
                steps: "Use 'Sign out other sessions' to keep your current session active while revoking others."
              }
            ];
      default:
        return isVi
          ? [
              {
                task: "Mở ứng dụng công việc trong 1 chạm",
                steps: "Chọn ứng dụng trong danh sách đã được cấp quyền để đăng nhập một lần không cần nhập lại mật khẩu."
              }
            ]
          : [
              {
                task: "Launch work apps in one click",
                steps: "Select any entitled app to sign in seamlessly via QTS SSO."
              }
            ];
    }
  })();

  return (
    <ModalDialog
      open={open}
      title={isVi ? `Trợ giúp · ${sectionLabel}` : `Help · ${sectionLabel}`}
      closeLabel={isVi ? "Đóng" : "Close"}
      testId="contextual-help-modal"
      onClose={onClose}
    >
      <div className="space-y-3.5 text-xs sm:text-sm">
        {items.map((item) => (
          <div
            key={item.task}
            className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3.5 space-y-1"
          >
            <div className="font-semibold text-[var(--text-primary)]">{item.task}</div>
            <p className="m-0 text-xs leading-relaxed text-[var(--text-secondary)]">
              {item.steps}
            </p>
          </div>
        ))}
        <div className="flex flex-wrap justify-between gap-2 border-t border-[var(--border-subtle)] pt-3">
          <button
            type="button"
            onClick={() => {
              onClose();
              onOpenTrust();
            }}
            className="wm-btn-secondary h-9 px-3 text-xs"
          >
            {isVi ? "Xem trạng thái hệ thống" : "View system status"}
          </button>
          <button type="button" onClick={onClose} className="wm-btn-primary h-9 px-4 text-xs">
            {isVi ? "Đã hiểu" : "Got it"}
          </button>
        </div>
      </div>
    </ModalDialog>
  );
}
