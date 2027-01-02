import { type FormEvent, useCallback, useEffect, useMemo, useState } from "react";
import { apiClient } from "../../api/client";
import type { IsolationMode, TenantResponse } from "../../api/types";
import { ConfirmDialog } from "../../components/ConfirmDialog";
import { PlusMarkIcon, RefreshArrowsIcon } from "../../components/Icons";
import { ModalDialog } from "../../components/ModalDialog";
import { ActionMenu } from "../../components/ui/ActionMenu";
import { SelectMenu } from "../../components/ui/SelectMenu";
import { StatusBadge } from "../../components/ui/StatusBadge";
import {
  isolationModeLabel,
  statusDotClass,
  statusLabel,
  statusPillClass
} from "../../components/statusStyles";
import type { UnitDetailTab } from "../../domain/navigation";
import { deriveUsernameFromEmail, suggestUnitSlug } from "../../domain/onboarding";
import { messages, type Locale } from "../../i18n/messages";

interface UnitsListPageProps {
  locale: Locale;
  canManageUnits?: boolean;
  onOpenUnit: (tenantId: string, tab?: UnitDetailTab) => void;
}

const SLUG_REGEX = /^[a-z0-9][a-z0-9-]{1,48}$/;
const RESERVED_SLUGS = new Set(["master", "platform"]);

export function UnitsListPage({ locale, canManageUnits = true, onOpenUnit }: UnitsListPageProps) {
  const isVi = locale === "vi";
  const m = messages[locale];
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [searchQuery, setSearchQuery] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [recentCreated, setRecentCreated] = useState<{
    tenantId: string;
    displayName: string;
    slug: string;
    pendingApproval: boolean;
  } | null>(null);

  const [showCreate, setShowCreate] = useState(false);
  const [displayName, setDisplayName] = useState("");
  const [slug, setSlug] = useState("");
  const [slugTouched, setSlugTouched] = useState(false);
  const [isolationMode, setIsolationMode] = useState<IsolationMode>("LOGICAL_REALM");
  const [ownerFullName, setOwnerFullName] = useState("");
  const [ownerEmail, setOwnerEmail] = useState("");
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

  const filteredTenants = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return tenants;
    return tenants.filter(
      (t) =>
        t.displayName.toLowerCase().includes(q) ||
        t.slug.toLowerCase().includes(q)
    );
  }, [tenants, searchQuery]);

  function openCreateModal() {
    setError(null);
    setDisplayName("");
    setSlug("");
    setSlugTouched(false);
    setIsolationMode("LOGICAL_REALM");
    setOwnerFullName("");
    setOwnerEmail("");
    setShowCreate(true);
  }

  function handleDisplayNameChange(nextName: string) {
    setDisplayName(nextName);
    if (!slugTouched) {
      setSlug(suggestUnitSlug(nextName));
    }
  }

  async function handleCreate(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setFeedback(null);
    setRecentCreated(null);
    const trimmedSlug = slug.trim().toLowerCase();
    if (trimmedSlug && (!SLUG_REGEX.test(trimmedSlug) || RESERVED_SLUGS.has(trimmedSlug))) {
      setError(
        isVi
          ? "Mã đơn vị phải từ 2–49 ký tự thường, số hoặc dấu gạch ngang (không dùng 'master', 'platform')."
          : "Unit code must be 2–49 lowercase letters, numbers, or hyphens."
      );
      return;
    }
    const cleanEmail = ownerEmail.trim().toLowerCase();
    const cleanOwnerName = ownerFullName.trim();
    setCreating(true);
    try {
      const res = await apiClient.createTenant({
        slug: trimmedSlug || undefined,
        displayName: displayName.trim(),
        isolationMode,
        initialAdminUsername: deriveUsernameFromEmail(cleanEmail),
        initialAdminEmail: cleanEmail,
        initialAdminFullName: cleanOwnerName || undefined
      });
      setShowCreate(false);
      setDisplayName("");
      setSlug("");
      setSlugTouched(false);
      setOwnerFullName("");
      setOwnerEmail("");

      const isPending = res.approvalStatus === "PENDING";
      setRecentCreated({
        tenantId: res.tenant.id,
        displayName: res.tenant.displayName,
        slug: res.tenant.slug,
        pendingApproval: isPending
      });
      setFeedback(
        isPending
          ? isVi
            ? `Đã gửi yêu cầu khởi tạo doanh nghiệp ${res.tenant.displayName} (${res.tenant.slug}) sang hàng đợi Phê duyệt.`
            : `Submitted provisioning request for ${res.tenant.displayName} (${res.tenant.slug}) for approval.`
          : isVi
            ? `Đã khởi tạo doanh nghiệp ${res.tenant.displayName} (${res.tenant.slug}) và tài khoản Chủ doanh nghiệp thành công.`
            : `Created ${res.tenant.displayName} (${res.tenant.slug}) and its Company Owner account.`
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

  const loginHost =
    typeof window !== "undefined" ? window.location.host : "sso.qtsgroup.vn";

  return (
    <div className="wm-enter space-y-5">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {isVi ? "Đơn vị" : "Units"}
          </h1>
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
          {canManageUnits && (
            <button
              type="button"
              onClick={openCreateModal}
              className="wm-btn-primary h-9 px-3.5 text-xs"
            >
              <PlusMarkIcon className="h-4 w-4" />
              <span>{isVi ? "Tạo đơn vị" : "Create unit"}</span>
            </button>
          )}
        </div>
      </div>

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}
      {feedback && (
        <div
          role="status"
          className="wm-alert-success flex flex-wrap items-center justify-between gap-3 px-4 py-3 text-sm"
        >
          <span>{feedback}</span>
          {recentCreated && (
            <div className="flex items-center gap-2">
              {recentCreated.pendingApproval ? (
                <a
                  href="#/approvals"
                  className="wm-btn-secondary h-8 px-3 text-xs no-underline"
                >
                  {isVi ? "Mở Phê duyệt →" : "Open Approvals →"}
                </a>
              ) : (
                <button
                  type="button"
                  onClick={() => onOpenUnit(recentCreated.tenantId, "overview")}
                  className="wm-btn-primary h-8 px-3 text-xs"
                >
                  {isVi ? "Quản lý đơn vị ngay →" : "Manage unit →"}
                </button>
              )}
            </div>
          )}
        </div>
      )}

      {tenants.length > 1 && (
        <div className="wm-card p-3">
          <input
            type="search"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder={
              isVi ? "Tìm nhanh theo tên doanh nghiệp hoặc mã đơn vị..." : "Search by company name or unit ID..."
            }
            className="wm-input h-9 text-xs"
          />
        </div>
      )}

      <div className="wm-table-region">
        <table className="wm-table w-full text-left text-sm">
          <thead>
            <tr>
              <th>{isVi ? "Đơn vị" : "Unit"}</th>
              <th>{isVi ? "Trạng thái" : "Status"}</th>
              <th>{isVi ? "Khóa chống xóa" : "Legal hold"}</th>
              <th className="text-right">{isVi ? "Thao tác" : "Actions"}</th>
            </tr>
          </thead>
          <tbody>
            {filteredTenants.length === 0 ? (
              <tr>
                <td colSpan={4} className="py-10 text-center text-sm text-[var(--text-secondary)]">
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              filteredTenants.map((t) => (
                <tr key={t.id}>
                  <td>
                    <button
                      type="button"
                      onClick={() => onOpenUnit(t.id, "overview")}
                      className="border-0 bg-transparent p-0 text-left font-semibold text-[var(--text-primary)] hover:text-[var(--accent-primary)] cursor-pointer"
                    >
                      {t.displayName}
                    </button>
                    <div className="font-mono text-xs text-[var(--text-muted)]">{t.slug}</div>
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
                            label: isVi ? "Gói phần mềm" : "Packages",
                            onSelect: () => onOpenUnit(t.id, "packages")
                          },
                          {
                            id: "branding",
                            label: isVi ? "Thương hiệu & Bảo mật" : "Branding & Security",
                            onSelect: () => onOpenUnit(t.id, "branding")
                          },
                          {
                            id: "integrations",
                            label: isVi ? "Kết nối nâng cao" : "Integrations",
                            hidden: !canManageUnits,
                            onSelect: () => onOpenUnit(t.id, "integrations")
                          },
                          {
                            id: "edit",
                            label: isVi ? "Sửa tên & khóa chống xóa" : "Edit name & legal hold",
                            hidden: !canManageUnits,
                            disabled: t.status === "DELETED",
                            onSelect: () => {
                              setError(null);
                              setEditing(t);
                              setEditDisplayName(t.displayName);
                              setEditLegalHold(t.legalHold);
                            }
                          },
                          {
                            id: "decommission",
                            label: isVi ? "Ngừng hoạt động" : "Decommission unit",
                            danger: true,
                            dividerBefore: true,
                            hidden: !canManageUnits,
                            disabled: t.legalHold || t.status !== "ACTIVE",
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

      {/* Fast, streamlined Create Company + Initial Company Owner modal */}
      <ModalDialog
        open={showCreate}
        title={isVi ? "Tạo doanh nghiệp mới" : "Create New Company"}
        subtitle={
          isVi
            ? "Đơn vị chỉ được tạo sau khi quản trị viên khác phê duyệt."
            : "Provisioned after a second administrator approves."
        }
        onClose={() => setShowCreate(false)}
      >
        <form onSubmit={(e) => void handleCreate(e)} className="space-y-4">
          {error && (
            <div role="alert" className="wm-alert-error px-3.5 py-2.5 text-xs">
              {error}
            </div>
          )}
          {/* Section 1: Company identity */}
          <div className="space-y-3 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3.5">
            <div className="text-[11px] font-semibold uppercase tracking-wide text-[var(--text-muted)]">
              {isVi ? "1. Thông tin doanh nghiệp" : "1. Company information"}
            </div>
            <div className="grid gap-3 sm:grid-cols-3">
              <label className="block space-y-1 text-xs sm:col-span-2">
                <span className="font-medium text-[var(--text-secondary)]">
                  {isVi ? "Tên doanh nghiệp *" : "Company name *"}
                </span>
                <input
                  type="text"
                  required
                  autoFocus
                  data-testid="create-unit-name-input"
                  value={displayName}
                  onChange={(e) => handleDisplayNameChange(e.target.value)}
                  placeholder={isVi ? "Công ty TNHH Minh Anh" : "Minh Anh Co., Ltd"}
                  className="wm-input"
                />
              </label>
              <label className="block space-y-1 text-xs">
                <span className="font-medium text-[var(--text-secondary)]">
                  {isVi ? "Mã đơn vị" : "Unit ID"}
                </span>
                <input
                  type="text"
                  data-testid="create-unit-slug-input"
                  value={slug}
                  onChange={(e) => {
                    setSlugTouched(true);
                    setSlug(e.target.value.toLowerCase());
                  }}
                  placeholder="minh-anh"
                  className="wm-input font-mono"
                />
              </label>
            </div>
            <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-[var(--text-secondary)]">
              <span>{isVi ? "Đăng nhập tại:" : "Sign-in:"}</span>
              <span className="rounded bg-[var(--surface-card)] px-1.5 py-0.5 font-mono text-[var(--text-primary)] border border-[var(--border-subtle)]">
                {loginHost}
              </span>
              <span>·</span>
              <span>{isVi ? "Mã đơn vị:" : "Unit ID:"}</span>
              <span className="rounded bg-[var(--surface-card)] px-1.5 py-0.5 font-mono font-semibold text-[var(--accent-primary)] border border-[var(--border-subtle)]">
                {slug.trim() || (isVi ? "tự sinh" : "auto")}
              </span>
            </div>
          </div>

          {/* Section 2: Initial Company Owner (just 2 natural fields!) */}
          <div className="space-y-3 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-3.5">
            <div className="text-[11px] font-semibold uppercase tracking-wide text-[var(--text-muted)]">
              {isVi ? "2. Chủ doanh nghiệp ban đầu" : "2. Initial Company Owner"}
            </div>
            <div className="grid gap-3 sm:grid-cols-2">
              <label className="block space-y-1 text-xs">
                <span className="font-medium text-[var(--text-secondary)]">
                  {isVi ? "Họ và tên Chủ doanh nghiệp *" : "Company Owner full name *"}
                </span>
                <input
                  type="text"
                  required
                  data-testid="create-unit-owner-name-input"
                  value={ownerFullName}
                  onChange={(e) => setOwnerFullName(e.target.value)}
                  placeholder={isVi ? "Nguyễn Văn An" : "Nguyen Van An"}
                  className="wm-input"
                />
              </label>
              <label className="block space-y-1 text-xs">
                <span className="font-medium text-[var(--text-secondary)]">
                  {isVi ? "Email Chủ doanh nghiệp *" : "Company Owner email *"}
                </span>
                <input
                  type="email"
                  required
                  data-testid="create-unit-owner-email-input"
                  value={ownerEmail}
                  onChange={(e) => setOwnerEmail(e.target.value)}
                  placeholder="an.nv@minhanh.vn"
                  className="wm-input"
                />
              </label>
            </div>
            <p className="m-0 text-[11px] text-[var(--text-muted)]">
              {isVi
                ? "Tài khoản Chủ doanh nghiệp sẽ được khởi tạo tự động cùng doanh nghiệp. Sau khi duyệt, bạn có thể cấp mật khẩu tạm chỉ với 1 bấm."
                : "The Company Owner account is created automatically with the company. You can issue a temporary password in 1 click once approved."}
            </p>
          </div>

          <details className="qts-details">
            <summary>
              {isVi ? "Tùy chọn kỹ thuật (hạ tầng triển khai)" : "Technical options (isolation mode)"}
            </summary>
            <div className="space-y-1 text-xs">
              <span className="block font-medium text-[var(--text-secondary)]">
                {isVi ? "Hạ tầng triển khai" : "Isolation mode"}
              </span>
              <SelectMenu
                ariaLabel={isVi ? "Hạ tầng triển khai" : "Isolation mode"}
                value={isolationMode}
                onChange={(val) => setIsolationMode(val as IsolationMode)}
                options={[
                  { value: "LOGICAL_REALM", label: isolationModeLabel("LOGICAL_REALM", locale) },
                  { value: "PHYSICAL_INSTANCE", label: isolationModeLabel("PHYSICAL_INSTANCE", locale) }
                ]}
                className="h-9 text-xs"
              />
            </div>
          </details>

          <div className="flex justify-end gap-2 pt-1">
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
              data-testid="create-unit-submit-btn"
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {creating
                ? isVi
                  ? "Đang gửi..."
                  : "Submitting..."
                : isVi
                  ? "Gửi yêu cầu tạo doanh nghiệp"
                  : "Submit company request"}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Edit Tenant Modal */}
      <ModalDialog
        open={editing !== null}
        title={isVi ? "Cập nhật thông tin đơn vị" : "Edit Unit Details"}
        onClose={() => setEditing(null)}
      >
        {editing && (
          <form onSubmit={(e) => void handleSaveEdit(e)} className="space-y-4">
            {error && (
              <div role="alert" className="wm-alert-error px-3.5 py-2.5 text-xs">
                {error}
              </div>
            )}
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
