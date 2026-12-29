import { type FormEvent, useCallback, useEffect, useState } from "react";
import { apiClient } from "../../api/client";
import type { IsolationMode, TenantResponse } from "../../api/types";
import { ConfirmDialog } from "../../components/ConfirmDialog";
import { PlusMarkIcon, RefreshArrowsIcon } from "../../components/Icons";
import { ModalDialog } from "../../components/ModalDialog";
import { ActionMenu } from "../../components/ui/ActionMenu";
import { StatusBadge } from "../../components/ui/StatusBadge";
import {
  isolationModeLabel,
  statusDotClass,
  statusLabel,
  statusPillClass
} from "../../components/statusStyles";
import type { UnitDetailTab } from "../../domain/navigation";
import { messages, type Locale } from "../../i18n/messages";

interface UnitsListPageProps {
  locale: Locale;
  onOpenUnit: (tenantId: string, tab?: UnitDetailTab) => void;
}

const SLUG_REGEX = /^[a-z0-9][a-z0-9-]{1,48}$/;
const RESERVED_SLUGS = new Set(["master", "platform"]);

export function UnitsListPage({ locale, onOpenUnit }: UnitsListPageProps) {
  const isVi = locale === "vi";
  const m = messages[locale];
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

  const [showCreate, setShowCreate] = useState(false);
  const [slug, setSlug] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [isolationMode, setIsolationMode] = useState<IsolationMode>("LOGICAL_REALM");
  const [initialAdminUsername, setInitialAdminUsername] = useState("");
  const [initialAdminEmail, setInitialAdminEmail] = useState("");
  const [creating, setCreating] = useState(false);

  const [editing, setEditing] = useState<TenantResponse | null>(null);
  const [editDisplayName, setEditDisplayName] = useState("");
  const [editLegalHold, setEditLegalHold] = useState(false);
  const [savingEdit, setSavingEdit] = useState(false);

  const [decommTarget, setDecommTarget] = useState<TenantResponse | null>(null);
  const [busyDecomm, setBusyDecomm] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await apiClient.listTenants();
      setTenants(list);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load units");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function handleCreate(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setFeedback(null);
    const trimmedSlug = slug.trim().toLowerCase();
    if (trimmedSlug && (!SLUG_REGEX.test(trimmedSlug) || RESERVED_SLUGS.has(trimmedSlug))) {
      setError(
        isVi
          ? "Mã đơn vị phải từ 2–49 ký tự thường, số hoặc dấu gạch ngang (không dùng 'master', 'platform')."
          : "Unit code must be 2–49 lowercase letters, numbers, or hyphens."
      );
      return;
    }
    setCreating(true);
    try {
      const res = await apiClient.createTenant({
        slug: trimmedSlug || undefined,
        displayName: displayName.trim(),
        isolationMode,
        initialAdminUsername: initialAdminUsername.trim(),
        initialAdminEmail: initialAdminEmail.trim()
      });
      setShowCreate(false);
      setSlug("");
      setDisplayName("");
      setInitialAdminUsername("");
      setInitialAdminEmail("");
      setFeedback(
        isVi
          ? `Đã gửi yêu cầu khởi tạo đơn vị ${res.tenant.displayName} (trạng thái: ${res.approvalStatus}).`
          : `Submitted provisioning request for ${res.tenant.displayName} (${res.approvalStatus}).`
      );
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create unit");
    } finally {
      setCreating(false);
    }
  }

  async function handleSaveEdit(e: FormEvent) {
    e.preventDefault();
    if (!editing) return;
    setSavingEdit(true);
    setError(null);
    setFeedback(null);
    try {
      await apiClient.updateTenant(editing.id, {
        displayName: editDisplayName.trim(),
        legalHold: editLegalHold,
        expectedVersion: editing.version
      });
      setEditing(null);
      setFeedback(isVi ? "Đã cập nhật thông tin đơn vị." : "Unit details updated.");
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to update unit");
    } finally {
      setSavingEdit(false);
    }
  }

  async function confirmDecommission() {
    if (!decommTarget) return;
    setBusyDecomm(true);
    setError(null);
    setFeedback(null);
    try {
      await apiClient.decommissionTenant(decommTarget.id);
      setFeedback(
        isVi
          ? `Đã gửi yêu cầu ngừng hoạt động đơn vị ${decommTarget.displayName} sang phê duyệt 2 lớp.`
          : `Submitted decommission request for ${decommTarget.displayName} for 4-eyes approval.`
      );
      setDecommTarget(null);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to decommission unit");
    } finally {
      setBusyDecomm(false);
    }
  }

  return (
    <div className="wm-enter space-y-6">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {isVi ? "Đơn vị" : "Units"}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Chọn một đơn vị để cấu hình gói phần mềm, thương hiệu, chính sách MFA và đồng bộ HRM/Silo."
              : "Select a unit to manage software packages, branding, MFA policy, and HRM/Silo sync."}
          </p>
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <button
            type="button"
            onClick={() => void load()}
            className="wm-btn-secondary h-9 px-3 text-xs"
          >
            <RefreshArrowsIcon className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
            <span className="hidden sm:inline">{m.common.refresh}</span>
          </button>
          <button
            type="button"
            onClick={() => setShowCreate(true)}
            className="wm-btn-primary h-9 px-3.5 text-xs"
          >
            <PlusMarkIcon className="h-4 w-4" />
            <span>{isVi ? "Tạo đơn vị" : "Create unit"}</span>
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
              <th>{isVi ? "Tên đơn vị" : "Unit name"}</th>
              <th>{isVi ? "Mã đơn vị" : "Unit ID"}</th>
              <th>{isVi ? "Mô hình cô lập" : "Isolation"}</th>
              <th>{isVi ? "Trạng thái" : "Status"}</th>
              <th>{isVi ? "Ngăn xóa đơn vị" : "Legal hold"}</th>
              <th className="text-right">{isVi ? "Thao tác" : "Actions"}</th>
            </tr>
          </thead>
          <tbody>
            {tenants.length === 0 ? (
              <tr>
                <td colSpan={6} className="py-10 text-center text-sm text-[var(--text-secondary)]">
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              tenants.map((t) => (
                <tr key={t.id}>
                  <td>
                    <button
                      type="button"
                      onClick={() => onOpenUnit(t.id, "overview")}
                      className="border-0 bg-transparent p-0 text-left font-semibold text-[var(--text-primary)] hover:text-[var(--accent-primary)] cursor-pointer"
                    >
                      {t.displayName}
                    </button>
                  </td>
                  <td className="font-mono text-xs text-[var(--text-secondary)]">{t.slug}</td>
                  <td className="text-xs text-[var(--text-secondary)]">
                    {isolationModeLabel(t.isolationMode, locale)}
                  </td>
                  <td>
                    <span className={`wm-pill ${statusPillClass(t.status)}`}>
                      <span className={`wm-dot ${statusDotClass(t.status)}`} aria-hidden="true" />
                      {statusLabel(t.status, locale)}
                    </span>
                  </td>
                  <td>
                    <StatusBadge
                      tone={t.legalHold ? "amber" : "neutral"}
                      label={
                        t.legalHold
                          ? isVi
                            ? "Đang bật"
                            : "Enabled"
                          : isVi
                            ? "Chưa bật"
                            : "Off"
                      }
                    />
                  </td>
                  <td className="text-right">
                    <div className="inline-flex items-center justify-end gap-1.5">
                      <button
                        type="button"
                        onClick={() => onOpenUnit(t.id, "overview")}
                        className="wm-btn-primary h-8 px-3 text-xs"
                      >
                        {isVi ? "Quản lý" : "Manage"}
                      </button>
                      <ActionMenu
                        ariaLabel={isVi ? `Thao tác cho ${t.displayName}` : `Actions for ${t.displayName}`}
                        items={[
                          {
                            id: "packages",
                            label: isVi ? "Gói phần mềm & Thương mại" : "Packages & Commercial",
                            onSelect: () => onOpenUnit(t.id, "packages")
                          },
                          {
                            id: "branding",
                            label: isVi ? "Thương hiệu & Chính sách MFA" : "Branding & MFA",
                            onSelect: () => onOpenUnit(t.id, "branding")
                          },
                          {
                            id: "integrations",
                            label: isVi ? "Đồng bộ HRM & Silo" : "HRM & Silo Sync",
                            onSelect: () => onOpenUnit(t.id, "integrations")
                          },
                          {
                            id: "edit",
                            label: isVi ? "Sửa tên & ngăn xóa" : "Edit name & legal hold",
                            onSelect: () => {
                              setEditing(t);
                              setEditDisplayName(t.displayName);
                              setEditLegalHold(t.legalHold);
                            }
                          },
                          {
                            id: "decommission",
                            label: isVi ? "Ngừng hoạt động đơn vị" : "Decommission unit",
                            danger: true,
                            dividerBefore: true,
                            disabled: t.legalHold || t.status === "DELETED" || t.status === "DECOMMISSIONING",
                            onSelect: () => setDecommTarget(t)
                          }
                        ]}
                      />
                    </div>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {/* Create Tenant Modal (Honest 4-eyes explanation per A11) */}
      <ModalDialog
        open={showCreate}
        title={isVi ? "Gửi yêu cầu tạo đơn vị mới" : "Request New Unit"}
        subtitle={
          isVi
            ? "Đơn vị chỉ được tạo sau khi yêu cầu này được quản trị viên thứ hai phê duyệt."
            : "This unit will only be provisioned after a second administrator approves the request."
        }
        onClose={() => setShowCreate(false)}
      >
        <form onSubmit={(e) => void handleCreate(e)} className="space-y-4">
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-[var(--text-secondary)]">
              {isVi ? "Tên hiển thị đơn vị *" : "Unit display name *"}
            </span>
            <input
              type="text"
              required
              value={displayName}
              onChange={(e) => setDisplayName(e.target.value)}
              placeholder="Công ty Cổ phần QTS"
              className="wm-input"
            />
          </label>
          <div className="grid gap-3 sm:grid-cols-2">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Mã đơn vị (tùy chọn)" : "Unit ID (optional)"}
              </span>
              <input
                type="text"
                value={slug}
                onChange={(e) => setSlug(e.target.value)}
                placeholder="qts"
                className="wm-input font-mono"
              />
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Mô hình cô lập" : "Isolation mode"}
              </span>
              <select
                value={isolationMode}
                onChange={(e) => setIsolationMode(e.target.value as IsolationMode)}
                className="wm-select"
              >
                <option value="LOGICAL_REALM">
                  {isolationModeLabel("LOGICAL_REALM", locale)}
                </option>
                <option value="PHYSICAL_INSTANCE">
                  {isolationModeLabel("PHYSICAL_INSTANCE", locale)}
                </option>
              </select>
            </label>
          </div>
          <div className="grid gap-3 sm:grid-cols-2">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Tên đăng nhập quản trị ban đầu *" : "Initial admin username *"}
              </span>
              <input
                type="text"
                required
                value={initialAdminUsername}
                onChange={(e) => setInitialAdminUsername(e.target.value)}
                placeholder="admin.qts"
                className="wm-input"
              />
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Email quản trị ban đầu *" : "Initial admin email *"}
              </span>
              <input
                type="email"
                required
                value={initialAdminEmail}
                onChange={(e) => setInitialAdminEmail(e.target.value)}
                placeholder="admin@qtsgroup.vn"
                className="wm-input"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setShowCreate(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {isVi ? "Hủy" : "Cancel"}
            </button>
            <button
              type="submit"
              disabled={creating}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {creating
                ? isVi
                  ? "Đang gửi..."
                  : "Submitting..."
                : isVi
                  ? "Gửi yêu cầu tạo đơn vị"
                  : "Submit creation request"}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Edit Tenant Modal (Clear slug guidance & Ngăn xóa đơn vị per A12) */}
      <ModalDialog
        open={editing !== null}
        title={isVi ? "Cập nhật thông tin đơn vị" : "Edit Unit Details"}
        onClose={() => setEditing(null)}
      >
        {editing && (
          <form onSubmit={(e) => void handleSaveEdit(e)} className="space-y-4">
            <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3 text-xs">
              <div className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Mã đơn vị cố định (dùng trong đường dẫn đăng nhập)" : "Fixed unit ID"}
              </div>
              <div className="mt-1 font-mono font-semibold text-[var(--text-primary)]">
                {editing.slug}
              </div>
            </div>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--text-secondary)]">
                {isVi ? "Tên hiển thị *" : "Display name *"}
              </span>
              <input
                type="text"
                required
                value={editDisplayName}
                onChange={(e) => setEditDisplayName(e.target.value)}
                className="wm-input"
              />
            </label>
            <label className="flex items-start gap-2.5 text-xs cursor-pointer">
              <input
                type="checkbox"
                checked={editLegalHold}
                onChange={(e) => setEditLegalHold(e.target.checked)}
                className="mt-0.5 h-4 w-4 rounded"
              />
              <span>
                <strong className="block text-[var(--text-primary)]">
                  {isVi ? "Ngăn xóa đơn vị (Legal Hold)" : "Prevent unit deletion (Legal Hold)"}
                </strong>
                <span className="text-[var(--text-secondary)]">
                  {isVi
                    ? "Khi bật, mọi thao tác ngừng hoạt động hoặc xóa đơn vị sẽ bị chặn cho tới khi gỡ cờ này."
                    : "Blocks decommission or deletion requests while active."}
                </span>
              </span>
            </label>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setEditing(null)}
                className="wm-btn-secondary h-9 px-4 text-xs"
              >
                {isVi ? "Hủy" : "Cancel"}
              </button>
              <button
                type="submit"
                disabled={savingEdit}
                className="wm-btn-primary h-9 px-4 text-xs"
              >
                {savingEdit ? (isVi ? "Đang lưu..." : "Saving...") : isVi ? "Lưu thay đổi" : "Save"}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={decommTarget !== null}
        title={isVi ? "Yêu cầu ngừng hoạt động đơn vị" : "Request unit decommission"}
        description={
          decommTarget
            ? isVi
              ? `Gửi yêu cầu ngừng hoạt động đơn vị ${decommTarget.displayName} (${decommTarget.slug}) sang hàng đợi phê duyệt 2 lớp. Đơn vị chỉ ngừng hoạt động sau khi có quản trị viên thứ hai phê duyệt.`
              : `Submit decommission request for ${decommTarget.displayName} (${decommTarget.slug}) for 4-eyes approval.`
            : ""
        }
        confirmLabel={isVi ? "Gửi yêu cầu ngừng đơn vị" : "Submit decommission"}
        cancelLabel={isVi ? "Hủy" : "Cancel"}
        destructive
        busy={busyDecomm}
        onCancel={() => setDecommTarget(null)}
        onConfirm={() => void confirmDecommission()}
      />
    </div>
  );
}
