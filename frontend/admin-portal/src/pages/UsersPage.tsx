import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { apiClient } from "../api/client";
import type {
  AdminMeResponse,
  HrmSyncStatusResponse,
  TenantResponse,
  UserResponse
} from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import {
  LockMarkIcon,
  PlusMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { ModalDialog } from "../components/ModalDialog";
import { statusDotClass, statusLabel, statusPillClass } from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface UsersPageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

interface PendingConfirm {
  title: string;
  description: string;
  confirmLabel: string;
  onConfirm: () => Promise<void>;
}

export function UsersPage({ locale, currentUser }: UsersPageProps) {
  const m = messages[locale];
  const headingId = useId();
  const tenantFilterId = useId();

  const [users, setUsers] = useState<UserResponse[]>([]);
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [hrmStatus, setHrmStatus] = useState<HrmSyncStatusResponse | null>(null);
  const [syncingHrm, setSyncingHrm] = useState(false);
  const [selectedTenantFilter, setSelectedTenantFilter] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [confirmState, setConfirmState] = useState<PendingConfirm | null>(null);
  const [confirmBusy, setConfirmBusy] = useState(false);

  const [showCreate, setShowCreate] = useState(false);
  const [tenantId, setTenantId] = useState(currentUser?.tenantId ?? "");
  const [employeeCode, setEmployeeCode] = useState("");
  const [email, setEmail] = useState("");
  const [firstName, setFirstName] = useState("");
  const [lastName, setLastName] = useState("");

  const [editingUser, setEditingUser] = useState<UserResponse | null>(null);
  const [editEmail, setEditEmail] = useState("");
  const [editFirstName, setEditFirstName] = useState("");
  const [editLastName, setEditLastName] = useState("");

  const authoritativeOnly = hrmStatus?.authoritativeOnly === true;
  const qsystemEnabled = hrmStatus?.qsystemEnabled === true;

  const load = useCallback(async (filterTenantId?: string) => {
    setLoading(true);
    setError(null);
    try {
      const [userList, tenantList, hrmSyncState] = await Promise.all([
        apiClient.listUsers(filterTenantId || undefined),
        apiClient.listTenants().catch(() => []),
        apiClient.getHrmSyncStatus(filterTenantId || undefined).catch(() => null)
      ]);
      setUsers(userList);
      setTenants(tenantList);
      if (hrmSyncState && typeof hrmSyncState.authoritativeOnly === "boolean") {
        setHrmStatus(hrmSyncState);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load users");
    } finally {
      setLoading(false);
    }
  }, []);

  async function handleSyncHrmNow() {
    setSyncingHrm(true);
    setError(null);
    setFeedback(null);
    try {
      const result = await apiClient.triggerHrmSync(selectedTenantFilter || undefined);
      setHrmStatus(result);
      if (result.lastStats) {
        setFeedback(
          m.users.hrmSyncSuccess(
            result.lastStats.created,
            result.lastStats.updated,
            result.lastStats.disabled,
            result.lastStats.enabled
          )
        );
      }
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to sync HRM");
    } finally {
      setSyncingHrm(false);
    }
  }

  useEffect(() => {
    void load(selectedTenantFilter);
  }, [load, selectedTenantFilter]);

  async function handleCreateLocal(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setFeedback(null);
    try {
      await apiClient.createLocalUser({
        tenantId: tenantId || undefined,
        employeeCode: employeeCode.trim(),
        email: email.trim(),
        firstName: firstName.trim(),
        lastName: lastName.trim()
      });
      setShowCreate(false);
      setEmployeeCode("");
      setEmail("");
      setFirstName("");
      setLastName("");
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create account");
    }
  }

  function startEditLocal(user: UserResponse) {
    if (user.identitySource !== "LOCAL") {
      return;
    }
    setError(null);
    setFeedback(null);
    setEditingUser(user);
    setEditEmail(user.email);
    const parts = user.fullName.trim().split(/\s+/);
    setEditFirstName(parts[0] ?? "");
    setEditLastName(parts.slice(1).join(" "));
  }

  async function handleSaveLocal(e: FormEvent) {
    e.preventDefault();
    if (!editingUser || editingUser.identitySource !== "LOCAL") return;
    setError(null);
    setFeedback(null);
    try {
      await apiClient.updateUser(editingUser.id, {
        email: editEmail.trim(),
        firstName: editFirstName.trim(),
        lastName: editLastName.trim() || undefined,
        expectedVersion: editingUser.version
      });
      setEditingUser(null);
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to update account");
    }
  }

  async function runAction(action: () => Promise<unknown>, successMessage: string) {
    setError(null);
    setFeedback(null);
    try {
      await action();
      setFeedback(successMessage);
      await load(selectedTenantFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : "User action failed");
    }
  }

  async function handleConfirmAccept() {
    if (!confirmState) return;
    setConfirmBusy(true);
    try {
      await confirmState.onConfirm();
    } finally {
      setConfirmBusy(false);
      setConfirmState(null);
    }
  }

  return (
    <div className="wm-enter space-y-6">
      <div className="flex flex-col gap-3 border-b border-[var(--border-subtle)] pb-4 sm:flex-row sm:flex-wrap sm:items-end sm:justify-between sm:pb-5">
        <div className="min-w-0">
          <h1
            id={headingId}
            className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl"
          >
            {m.users.title}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">{m.users.subtitle}</p>
        </div>
        <div className="flex flex-col gap-2 sm:flex-row sm:flex-wrap sm:items-center">
          {currentUser?.global && tenants.length > 0 && (
            <div className="w-full sm:w-auto">
              <label htmlFor={tenantFilterId} className="sr-only">
                {m.common.filterByTenant}
              </label>
              <select
                id={tenantFilterId}
                value={selectedTenantFilter}
                onChange={(e) => setSelectedTenantFilter(e.target.value)}
                className="wm-input w-full sm:w-auto py-1.5 px-2.5 text-xs"
              >
                <option value="">{m.common.allTenants}</option>
                {tenants.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.displayName} ({t.slug})
                  </option>
                ))}
              </select>
            </div>
          )}
          <div className="grid grid-cols-2 gap-2 sm:flex sm:items-center">
            <button
              type="button"
              onClick={() => void load(selectedTenantFilter)}
              className="wm-btn-secondary w-full sm:w-auto text-xs sm:text-sm"
            >
              <RefreshArrowsIcon
                className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
              />
              {m.common.refresh}
            </button>
            {qsystemEnabled && (
              <button
                type="button"
                data-testid="sync-hrm-now-btn"
                disabled={syncingHrm || hrmStatus?.running}
                onClick={() => void handleSyncHrmNow()}
                className="wm-btn-primary w-full sm:w-auto text-xs sm:text-sm"
              >
                <RefreshArrowsIcon
                  className={`h-4 w-4 ${syncingHrm || hrmStatus?.running ? "animate-spin" : ""}`}
                />
                {syncingHrm || hrmStatus?.running ? m.users.hrmSyncing : m.users.hrmSyncNowButton}
              </button>
            )}
            {!authoritativeOnly && (
              <button
                type="button"
                aria-haspopup="dialog"
                data-testid="open-create-local-user-btn"
                onClick={() => {
                  setError(null);
                  setFeedback(null);
                  setShowCreate(true);
                }}
                className="wm-btn-primary w-full sm:w-auto text-xs sm:text-sm"
              >
                <PlusMarkIcon className="h-4 w-4" />
                {m.users.createLocalButton}
              </button>
            )}
          </div>
        </div>
      </div>

      {authoritativeOnly || qsystemEnabled ? (
        <div
          data-testid="hrm-authoritative-banner"
          className="wm-alert-info flex flex-wrap items-start justify-between gap-3 px-4 py-3 text-xs leading-relaxed"
        >
          <div className="flex items-start gap-2.5">
            <LockMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
            <div>
              <div className="font-semibold text-[var(--text-primary)]">
                {m.users.hrmAuthoritativeTitle}
              </div>
              <p className="mt-0.5 mb-0 text-[var(--text-secondary)]">
                {m.users.hrmAuthoritativeNotice}
              </p>
              {hrmStatus && (
                <div className="mt-1.5 flex flex-wrap items-center gap-3 text-[11px] text-[var(--text-secondary)]">
                  <span>
                    {m.users.hrmLastSyncLabel}:{" "}
                    <strong className="font-medium text-[var(--text-primary)] tabular-nums">
                      {hrmStatus.lastSyncAt
                        ? new Date(hrmStatus.lastSyncAt).toLocaleString(locale === "vi" ? "vi-VN" : "en-US")
                        : m.users.hrmNeverSynced}
                    </strong>
                  </span>
                  {hrmStatus.reconcileIntervalMs > 0 && (
                    <span>
                      · {m.users.hrmIntervalHint(Math.max(1, Math.round(hrmStatus.reconcileIntervalMs / 60000)))}
                    </span>
                  )}
                  {hrmStatus.lastError && (
                    <span className="text-[var(--danger-text)]">· {hrmStatus.lastError}</span>
                  )}
                </div>
              )}
            </div>
          </div>
          {qsystemEnabled && (
            <span
              className={`wm-pill shrink-0 ${
                hrmStatus?.lastSyncOutcome === "FAILED" ? "wm-pill-red" : "wm-pill-green"
              }`}
            >
              <span
                className={`wm-dot ${
                  hrmStatus?.lastSyncOutcome === "FAILED" ? "wm-dot-red" : "wm-dot-green"
                }`}
                aria-hidden="true"
              />
              {hrmStatus?.lastSyncOutcome === "FAILED"
                ? m.users.hrmFailedBadge
                : m.users.hrmConnectedBadge}
            </span>
          )}
        </div>
      ) : (
        <div className="wm-alert-info flex items-start gap-2.5 px-4 py-3 text-xs leading-relaxed">
          <LockMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
          <span>{m.users.hrmNotice}</span>
        </div>
      )}

      {error && !showCreate && !editingUser && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}
      {feedback && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {feedback}
        </div>
      )}

      <ModalDialog
        open={showCreate}
        title={m.users.createLocalTitle}
        size="lg"
        closeLabel={m.common.close}
        testId="create-local-user-modal"
        onClose={() => {
          setShowCreate(false);
          setError(null);
        }}
      >
        <form onSubmit={(e) => void handleCreateLocal(e)} className="space-y-5">
          {error && (
            <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
              {error}
            </div>
          )}
          <div className="grid gap-4 md:grid-cols-2">
            {currentUser?.global && (
              <label className="block text-sm md:col-span-2">
                <span className="font-medium text-[var(--text-primary)]">{m.common.tenant}</span>
                <select
                  required
                  value={tenantId}
                  onChange={(e) => setTenantId(e.target.value)}
                  className="wm-input mt-1.5"
                >
                  <option value="">--</option>
                  {tenants.map((t) => (
                    <option key={t.id} value={t.id}>
                      {t.displayName} ({t.slug})
                    </option>
                  ))}
                </select>
              </label>
            )}
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">{m.users.employeeCode}</span>
              <input
                required
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={employeeCode}
                onChange={(e) => setEmployeeCode(e.target.value)}
                placeholder="NV-010"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">{m.users.email}</span>
              <input
                required
                type="email"
                autoComplete="email"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="nhanvien@qtsgroup.vn"
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">{m.users.firstName}</span>
              <input
                required
                value={firstName}
                onChange={(e) => setFirstName(e.target.value)}
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">{m.users.lastName}</span>
              <input
                required
                value={lastName}
                onChange={(e) => setLastName(e.target.value)}
                className="wm-input mt-1.5"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
            <button
              type="button"
              onClick={() => {
                setShowCreate(false);
                setError(null);
              }}
              className="wm-btn-secondary"
            >
              {m.common.cancel}
            </button>
            <button type="submit" className="wm-btn-primary">
              {m.common.submit}
            </button>
          </div>
        </form>
      </ModalDialog>

      <ModalDialog
        open={editingUser !== null}
        title={editingUser ? `${m.users.editProfileTitle}: ${editingUser.employeeCode}` : m.users.editProfileTitle}
        size="md"
        closeLabel={m.common.close}
        testId="edit-local-user-modal"
        onClose={() => {
          setEditingUser(null);
          setError(null);
        }}
      >
        {editingUser && (
          <form onSubmit={(e) => void handleSaveLocal(e)} className="space-y-5">
            {error && (
              <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
                {error}
              </div>
            )}
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm md:col-span-2">
                <span className="font-medium text-[var(--text-primary)]">{m.users.email}</span>
                <input
                  required
                  type="email"
                  autoComplete="email"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={editEmail}
                  onChange={(e) => setEditEmail(e.target.value)}
                  className="wm-input mt-1.5"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.users.firstName}</span>
                <input
                  required
                  value={editFirstName}
                  onChange={(e) => setEditFirstName(e.target.value)}
                  className="wm-input mt-1.5"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.users.lastName}</span>
                <input
                  value={editLastName}
                  onChange={(e) => setEditLastName(e.target.value)}
                  className="wm-input mt-1.5"
                />
              </label>
            </div>
            <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
              <button
                type="button"
                onClick={() => {
                  setEditingUser(null);
                  setError(null);
                }}
                className="wm-btn-secondary"
              >
                {m.common.cancel}
              </button>
              <button type="submit" className="wm-btn-primary">
                {m.common.save}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      {/* Native Mobile Card List (< md) */}
      <div className="space-y-3 md:hidden">
        {users.length === 0 ? (
          <div className="wm-card px-4 py-8 text-center text-sm text-[var(--text-secondary)]">
            {loading ? m.common.loading : m.common.noData}
          </div>
        ) : (
          users.map((user) => {
            const isHrm = user.identitySource === "HRM";
            const isLocal = user.identitySource === "LOCAL";
            return (
              <article
                key={`mobile-${user.id}`}
                data-testid={`mobile-user-card-${user.employeeCode}`}
                className="wm-card p-4 space-y-3"
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="truncate text-sm font-semibold text-[var(--text-primary)]">
                      {user.fullName}
                    </div>
                    <div className="truncate text-xs text-[var(--text-secondary)]">{user.email}</div>
                    <div className="mt-0.5 font-mono text-[11px] text-[var(--text-muted)]">
                      {user.employeeCode}
                    </div>
                  </div>
                  <span className={`wm-pill shrink-0 ${statusPillClass(user.status)}`}>
                    <span className={`wm-dot ${statusDotClass(user.status)}`} aria-hidden="true" />
                    {statusLabel(user.status, locale)}
                  </span>
                </div>

                <div className="flex flex-wrap items-center gap-2 text-xs">
                  {isHrm ? (
                    <span className="wm-pill wm-pill-blue">
                      <LockMarkIcon className="h-3 w-3" />
                      {m.users.hrmReadOnlyBadge}
                    </span>
                  ) : isLocal ? (
                    <span className="wm-pill wm-pill-green">{m.users.localEditableBadge}</span>
                  ) : (
                    <span className="wm-pill wm-pill-neutral">{user.identitySource}</span>
                  )}
                  <button
                    type="button"
                    aria-pressed={user.legalHold}
                    onClick={() =>
                      void runAction(
                        () =>
                          apiClient.updateUser(user.id, {
                            legalHold: !user.legalHold,
                            expectedVersion: user.version
                          }),
                        m.users.toggleLegalHold
                      )
                    }
                    className={`wm-pill cursor-pointer ${
                      user.legalHold ? "wm-pill-amber" : "wm-pill-neutral"
                    }`}
                  >
                    <span
                      className={`wm-dot ${user.legalHold ? "wm-dot-amber" : "wm-dot-neutral"}`}
                      aria-hidden="true"
                    />
                    {m.common.legalHold}: {user.legalHold ? m.common.yes : m.common.no}
                  </button>
                </div>

                <div className="grid grid-cols-2 gap-2 border-t border-[var(--border-subtle)] pt-3">
                  {isLocal && !authoritativeOnly && (
                    <button
                      type="button"
                      onClick={() => startEditLocal(user)}
                      className="wm-btn-secondary w-full text-xs"
                    >
                      {m.users.editProfile}
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() =>
                      setConfirmState({
                        title: m.users.confirmRevokeTitle,
                        description: m.users.confirmRevokeBody(user.employeeCode),
                        confirmLabel: m.users.revokeSessions,
                        onConfirm: () =>
                          runAction(
                            () => apiClient.revokeUserSessions(user.id),
                            m.users.sessionsRevoked
                          )
                      })
                    }
                    className="wm-btn-secondary w-full text-xs"
                  >
                    {m.users.revokeSessions}
                  </button>
                  <button
                    type="button"
                    onClick={() =>
                      setConfirmState({
                        title: m.users.confirmResetMfaTitle,
                        description: m.users.confirmResetMfaBody(user.employeeCode),
                        confirmLabel: m.users.resetMfa,
                        onConfirm: () =>
                          runAction(
                            () => apiClient.resetUserMfa(user.id),
                            m.users.mfaReset
                          )
                      })
                    }
                    className="wm-btn-secondary w-full text-xs"
                  >
                    {m.users.resetMfa}
                  </button>
                  {user.status !== "DELETING" && user.status !== "DELETED" && (
                    <button
                      type="button"
                      onClick={() =>
                        setConfirmState({
                          title: m.users.confirmDeleteTitle,
                          description: m.users.confirmDeleteBody(user.employeeCode),
                          confirmLabel: m.users.requestDelete,
                          onConfirm: () =>
                            runAction(
                              () => apiClient.requestUserDelete(user.id),
                              m.users.deleteRequested
                            )
                        })
                      }
                      className={`wm-btn-danger w-full text-xs ${isLocal && !authoritativeOnly ? "" : "col-span-2"}`}
                    >
                      {m.users.requestDelete}
                    </button>
                  )}
                  {user.status === "DELETING" && (
                    <button
                      type="button"
                      onClick={() =>
                        setConfirmState({
                          title: m.users.confirmFinalizeDeleteTitle,
                          description: m.users.confirmFinalizeDeleteBody(user.employeeCode),
                          confirmLabel: m.users.finalizeDelete,
                          onConfirm: () =>
                            runAction(
                              () => apiClient.finalizeUserDelete(user.id),
                              m.users.finalizeDelete
                            )
                        })
                      }
                      className="wm-btn-danger-solid col-span-2 w-full text-xs"
                    >
                      {m.users.finalizeDelete}
                    </button>
                  )}
                </div>
              </article>
            );
          })
        )}
      </div>

      <div tabIndex={0} role="region" aria-labelledby={headingId} className="wm-table-region hidden md:block">
        <table className="min-w-full text-sm">
          <thead className="text-left text-xs font-medium">
            <tr>
              <th scope="col" className="px-4 py-3">{m.users.employeeCode}</th>
              <th scope="col" className="px-4 py-3">{m.users.fullName}</th>
              <th scope="col" className="px-4 py-3">{m.users.source}</th>
              <th scope="col" className="px-4 py-3">{m.common.status}</th>
              <th scope="col" className="px-4 py-3">{m.common.legalHold}</th>
              <th scope="col" className="px-4 py-3 text-right">{m.common.actions}</th>
            </tr>
          </thead>
          <tbody>
            {users.length === 0 ? (
              <tr>
                <td colSpan={6} className="px-4 py-10 text-center text-[var(--text-secondary)]">
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              users.map((user) => {
                const isHrm = user.identitySource === "HRM";
                const isLocal = user.identitySource === "LOCAL";
                return (
                  <tr key={user.id} data-testid={`user-row-${user.employeeCode}`}>
                    <th
                      scope="row"
                      className="px-4 py-3.5 text-left font-mono text-xs font-medium text-[var(--text-primary)] tabular-nums"
                    >
                      {user.employeeCode}
                    </th>
                    <td className="px-4 py-3.5">
                      <div className="font-medium text-[var(--text-primary)]">{user.fullName}</div>
                      <div className="text-xs text-[var(--text-secondary)]">{user.email}</div>
                    </td>
                    <td className="px-4 py-3.5">
                      {isHrm ? (
                        <span
                          data-testid="badge-hrm-readonly"
                          className="wm-pill wm-pill-blue"
                        >
                          <LockMarkIcon className="h-3 w-3" />
                          {m.users.hrmReadOnlyBadge}
                        </span>
                      ) : isLocal ? (
                        <span
                          data-testid="badge-local-editable"
                          className="wm-pill wm-pill-green"
                        >
                          {m.users.localEditableBadge}
                        </span>
                      ) : (
                        <span className="wm-pill wm-pill-neutral">{user.identitySource}</span>
                      )}
                    </td>
                    <td className="px-4 py-3.5">
                      <span
                        title={user.status}
                        className={`wm-pill ${statusPillClass(user.status)}`}
                      >
                        <span className={`wm-dot ${statusDotClass(user.status)}`} aria-hidden="true" />
                        {statusLabel(user.status, locale)}
                      </span>
                    </td>
                    <td className="px-4 py-3.5">
                      <button
                        type="button"
                        aria-pressed={user.legalHold}
                        onClick={() =>
                          void runAction(
                            () =>
                              apiClient.updateUser(user.id, {
                                legalHold: !user.legalHold,
                                expectedVersion: user.version
                              }),
                            m.users.toggleLegalHold
                          )
                        }
                        className={`wm-pill cursor-pointer transition-colors ${
                          user.legalHold ? "wm-pill-amber" : "wm-pill-neutral"
                        }`}
                      >
                        <span
                          className={`wm-dot ${user.legalHold ? "wm-dot-amber" : "wm-dot-neutral"}`}
                          aria-hidden="true"
                        />
                        {user.legalHold ? m.common.yes : m.common.no}
                      </button>
                    </td>
                    <td className="px-4 py-3.5 text-right">
                      <div className="inline-flex flex-wrap justify-end gap-1.5">
                        {isLocal && !authoritativeOnly && (
                          <button
                            type="button"
                            data-testid={`edit-profile-btn-${user.employeeCode}`}
                            onClick={() => startEditLocal(user)}
                            className="wm-btn-secondary py-1 px-2 text-xs"
                          >
                            {m.users.editProfile}
                          </button>
                        )}
                        <button
                          type="button"
                          data-testid={`revoke-sessions-btn-${user.employeeCode}`}
                          onClick={() =>
                            setConfirmState({
                              title: m.users.confirmRevokeTitle,
                              description: m.users.confirmRevokeBody(user.employeeCode),
                              confirmLabel: m.users.revokeSessions,
                              onConfirm: () =>
                                runAction(
                                  () => apiClient.revokeUserSessions(user.id),
                                  m.users.sessionsRevoked
                                )
                            })
                          }
                          className="wm-btn-secondary py-1 px-2 text-xs"
                        >
                          {m.users.revokeSessions}
                        </button>
                        <button
                          type="button"
                          data-testid={`reset-mfa-btn-${user.employeeCode}`}
                          onClick={() =>
                            setConfirmState({
                              title: m.users.confirmResetMfaTitle,
                              description: m.users.confirmResetMfaBody(user.employeeCode),
                              confirmLabel: m.users.resetMfa,
                              onConfirm: () =>
                                runAction(
                                  () => apiClient.resetUserMfa(user.id),
                                  m.users.mfaReset
                                )
                            })
                          }
                          className="wm-btn-secondary py-1 px-2 text-xs"
                        >
                          {m.users.resetMfa}
                        </button>
                        {user.status !== "DELETING" && user.status !== "DELETED" && (
                          <button
                            type="button"
                            onClick={() =>
                              setConfirmState({
                                title: m.users.confirmDeleteTitle,
                                description: m.users.confirmDeleteBody(user.employeeCode),
                                confirmLabel: m.users.requestDelete,
                                onConfirm: () =>
                                  runAction(
                                    () => apiClient.requestUserDelete(user.id),
                                    m.users.deleteRequested
                                  )
                              })
                            }
                            className="wm-btn-danger py-1 px-2 text-xs"
                          >
                            {m.users.requestDelete}
                          </button>
                        )}
                        {user.status === "DELETING" && (
                          <button
                            type="button"
                            onClick={() =>
                              setConfirmState({
                                title: m.users.confirmFinalizeDeleteTitle,
                                description: m.users.confirmFinalizeDeleteBody(user.employeeCode),
                                confirmLabel: m.users.finalizeDelete,
                                onConfirm: () =>
                                  runAction(
                                    () => apiClient.finalizeUserDelete(user.id),
                                    m.users.finalizeDelete
                                  )
                              })
                            }
                            className="wm-btn-danger-solid py-1 px-2 text-xs"
                          >
                            {m.users.finalizeDelete}
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      <ConfirmDialog
        open={confirmState !== null}
        title={confirmState?.title ?? ""}
        description={confirmState?.description ?? ""}
        confirmLabel={confirmState?.confirmLabel ?? m.common.confirm}
        cancelLabel={m.common.cancel}
        busy={confirmBusy}
        onConfirm={() => void handleConfirmAccept()}
        onCancel={() => setConfirmState(null)}
      />
    </div>
  );
}
