import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { apiClient } from "../api/client";
import type { IsolationMode, TenantResponse } from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import {
  AlertMarkIcon,
  PlusMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { ModalDialog } from "../components/ModalDialog";
import {
  isolationModeLabel,
  statusDotClass,
  statusLabel,
  statusPillClass
} from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface TenantsPageProps {
  locale: Locale;
}

interface PendingConfirm {
  title: string;
  description: string;
  confirmLabel: string;
  onConfirm: () => Promise<void>;
}

const SLUG_REGEX = /^[a-z0-9][a-z0-9-]{1,48}$/;
const RESERVED_SLUGS = new Set(["master", "platform"]);

export function TenantsPage({ locale }: TenantsPageProps) {
  const m = messages[locale];
  const headingId = useId();
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [confirmState, setConfirmState] = useState<PendingConfirm | null>(null);
  const [confirmBusy, setConfirmBusy] = useState(false);

  const [showCreate, setShowCreate] = useState(false);
  const [slug, setSlug] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [isolationMode, setIsolationMode] = useState<IsolationMode>("LOGICAL_REALM");
  const [initialAdminUsername, setInitialAdminUsername] = useState("");
  const [initialAdminEmail, setInitialAdminEmail] = useState("");

  const [editing, setEditing] = useState<TenantResponse | null>(null);
  const [editSlug, setEditSlug] = useState("");
  const [editDisplayName, setEditDisplayName] = useState("");
  const [editLegalHold, setEditLegalHold] = useState(false);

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
    const trimmedSlug = slug.trim();
    if (trimmedSlug && (!SLUG_REGEX.test(trimmedSlug) || RESERVED_SLUGS.has(trimmedSlug))) {
      setError(m.tenants.slugInvalid);
      return;
    }
    try {
      const res = await apiClient.createTenant({
        ...(trimmedSlug ? { slug: trimmedSlug } : {}),
        displayName: displayName.trim(),
        isolationMode,
        initialAdminUsername: initialAdminUsername.trim(),
        initialAdminEmail: initialAdminEmail.trim()
      });
      setFeedback(`${m.tenants.approvalCreated}: ${res.tenant.slug}`);
      setShowCreate(false);
      setSlug("");
      setDisplayName("");
      setInitialAdminUsername("");
      setInitialAdminEmail("");
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create unit");
    }
  }

  function startEdit(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    setEditing(tenant);
    setEditSlug(tenant.slug);
    setEditDisplayName(tenant.displayName);
    setEditLegalHold(tenant.legalHold);
  }

  async function executeSaveEdit(
    target: TenantResponse,
    nextSlug: string,
    nextDisplayName: string,
    nextLegalHold: boolean
  ) {
    setError(null);
    setFeedback(null);
    try {
      const slugChanged = nextSlug !== target.slug;
      await apiClient.updateTenant(target.id, {
        ...(slugChanged ? { slug: nextSlug } : {}),
        displayName: nextDisplayName,
        legalHold: nextLegalHold,
        expectedVersion: target.version
      });
      setFeedback(m.tenants.updatedSuccess);
      setEditing(null);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to update unit");
    }
  }

  async function handleSaveEdit(e: FormEvent) {
    e.preventDefault();
    if (!editing) return;
    setError(null);
    setFeedback(null);

    const nextSlug = editing.status === "ACTIVE" ? editSlug.trim() : editing.slug;
    const nextDisplayName = editDisplayName.trim();
    const slugChanged = nextSlug !== editing.slug;

    if (slugChanged) {
      if (!SLUG_REGEX.test(nextSlug) || RESERVED_SLUGS.has(nextSlug)) {
        setError(m.tenants.slugInvalid);
        return;
      }
      const target = editing;
      setConfirmState({
        title: m.tenants.confirmRenameSlugTitle,
        description: m.tenants.confirmRenameSlugBody(target.slug, nextSlug),
        confirmLabel: m.tenants.confirmRenameSlugButton,
        onConfirm: () => executeSaveEdit(target, nextSlug, nextDisplayName, editLegalHold)
      });
      return;
    }

    await executeSaveEdit(editing, nextSlug, nextDisplayName, editLegalHold);
  }

  async function executeDecommission(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    try {
      await apiClient.decommissionTenant(tenant.id);
      setFeedback(`${m.tenants.decommissionRequested}: ${tenant.displayName}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to request deactivation");
    }
  }

  async function executeFinalizeDecommission(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    try {
      const res = await apiClient.finalizeDecommissionTenant(tenant.id);
      setFeedback(`${m.tenants.finalizedSuccess}: ${statusLabel(res.status, locale)}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to finalize removal");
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
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[var(--border-subtle)] pb-5">
        <div>
          <h1
            id={headingId}
            className="font-editorial m-0 text-2xl font-semibold text-[var(--text-primary)] sm:text-3xl"
          >
            {m.tenants.title}
          </h1>
          <p className="mt-1.5 mb-0 text-sm text-[var(--text-secondary)]">{m.tenants.subtitle}</p>
        </div>
        <div className="flex items-center gap-2">
          <button type="button" onClick={() => void load()} className="wm-btn-secondary">
            <RefreshArrowsIcon
              className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
            />
            {m.common.refresh}
          </button>
          <button
            type="button"
            aria-haspopup="dialog"
            data-testid="open-create-tenant-btn"
            onClick={() => {
              setError(null);
              setFeedback(null);
              setShowCreate(true);
            }}
            className="wm-btn-primary"
          >
            <PlusMarkIcon className="h-4 w-4" />
            {m.tenants.createButton}
          </button>
        </div>
      </div>

      {error && !showCreate && !editing && (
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
        title={m.tenants.createTitle}
        subtitle={m.tenants.unitIdAutoNote}
        size="md"
        closeLabel={m.common.close}
        testId="create-tenant-modal"
        onClose={() => {
          setShowCreate(false);
          setError(null);
        }}
      >
        <form onSubmit={(e) => void handleCreate(e)} className="space-y-5">
          {error && (
            <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
              {error}
            </div>
          )}
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[var(--text-primary)]">{m.tenants.displayName}</span>
              <input
                required
                name="displayName"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="Công ty Thành viên QTS"
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">
                {m.tenants.initialAdminUsername}
              </span>
              <input
                required
                name="initialAdminUsername"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={initialAdminUsername}
                onChange={(e) => setInitialAdminUsername(e.target.value)}
                placeholder="quantri.donvi"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[var(--text-primary)]">
                {m.tenants.initialAdminEmail}
              </span>
              <input
                required
                name="initialAdminEmail"
                type="email"
                autoComplete="email"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={initialAdminEmail}
                onChange={(e) => setInitialAdminEmail(e.target.value)}
                placeholder="admin@qtsgroup.vn"
                className="wm-input mt-1.5"
              />
            </label>
          </div>

          <details className="qts-details">
            <summary>{m.tenants.advancedSection}</summary>
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">
                  {m.tenants.unitIdOptionalLabel}
                </span>
                <input
                  name="slug"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  value={slug}
                  onChange={(e) => setSlug(e.target.value)}
                  placeholder={m.tenants.unitIdOptionalPlaceholder}
                  className="wm-input mt-1.5 font-mono"
                />
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">
                  {m.tenants.isolationMode}
                </span>
                <select
                  name="isolationMode"
                  value={isolationMode}
                  onChange={(e) => setIsolationMode(e.target.value as IsolationMode)}
                  className="wm-input mt-1.5"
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
          </details>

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
        open={editing !== null}
        title={
          editing ? (
            <>
              {m.tenants.editButton}: {editing.displayName}
            </>
          ) : (
            m.tenants.editButton
          )
        }
        subtitle={editing ? `${m.tenants.unitId}: ${editing.slug}` : undefined}
        size="md"
        closeLabel={m.common.close}
        testId="edit-tenant-modal"
        onClose={() => {
          setEditing(null);
          setError(null);
        }}
      >
        {editing && (
          <form onSubmit={(e) => void handleSaveEdit(e)} className="space-y-5">
            {error && (
              <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
                {error}
              </div>
            )}
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">{m.tenants.unitId}</span>
                <input
                  required
                  name="editSlug"
                  data-testid="edit-tenant-slug-input"
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  disabled={editing.status !== "ACTIVE"}
                  value={editSlug}
                  onChange={(e) => setEditSlug(e.target.value)}
                  className="wm-input mt-1.5 font-mono"
                />
                {editing.status !== "ACTIVE" && (
                  <span className="mt-1 block text-xs text-[var(--text-muted)]">
                    {m.tenants.slugRenameOnlyActiveHint}
                  </span>
                )}
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[var(--text-primary)]">
                  {m.tenants.displayName}
                </span>
                <input
                  required
                  name="editDisplayName"
                  data-testid="edit-tenant-displayname-input"
                  value={editDisplayName}
                  onChange={(e) => setEditDisplayName(e.target.value)}
                  className="wm-input mt-1.5"
                />
              </label>
              <label className="flex items-start gap-2.5 text-sm text-[var(--text-primary)] cursor-pointer md:col-span-2">
                <input
                  type="checkbox"
                  checked={editLegalHold}
                  onChange={(e) => setEditLegalHold(e.target.checked)}
                  className="mt-0.5 h-4 w-4 rounded"
                />
                <span>
                  <span className="font-medium block">{m.common.legalHold}</span>
                  <span className="text-xs text-[var(--text-muted)]">{m.common.legalHoldHint}</span>
                </span>
              </label>
            </div>
            {editing.status === "ACTIVE" &&
              editSlug.trim() !== "" &&
              editSlug.trim() !== editing.slug && (
                <div
                  role="note"
                  data-testid="edit-tenant-slug-warning"
                  className="wm-alert-warning flex items-start gap-2.5 px-4 py-3 text-xs"
                >
                  <AlertMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>{m.tenants.slugRenameWarning(editing.slug, editSlug.trim())}</span>
                </div>
              )}
            <div className="flex justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
              <button
                type="button"
                onClick={() => {
                  setEditing(null);
                  setError(null);
                }}
                className="wm-btn-secondary"
              >
                {m.common.cancel}
              </button>
              <button type="submit" data-testid="save-tenant-edit-btn" className="wm-btn-primary">
                {m.common.save}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      <div tabIndex={0} role="region" aria-labelledby={headingId} className="wm-table-region">
        <table className="min-w-full text-sm">
          <thead className="text-left text-xs font-medium">
            <tr>
              <th scope="col" className="px-4 py-3">
                {m.tenants.displayName}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.tenants.unitId}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.tenants.isolationMode}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.common.status}
              </th>
              <th scope="col" className="px-4 py-3">
                {m.common.legalHold}
              </th>
              <th scope="col" className="px-4 py-3 text-right">
                {m.common.actions}
              </th>
            </tr>
          </thead>
          <tbody>
            {tenants.length === 0 ? (
              <tr>
                <td colSpan={6} className="px-4 py-10 text-center text-[var(--text-secondary)]">
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              tenants.map((tenant) => (
                <tr key={tenant.id}>
                  <th
                    scope="row"
                    className="px-4 py-3.5 text-left font-medium text-[var(--text-primary)]"
                  >
                    {tenant.displayName}
                  </th>
                  <td className="px-4 py-3.5 font-mono text-xs text-[var(--text-secondary)] tabular-nums">
                    {tenant.slug}
                  </td>
                  <td className="px-4 py-3.5 text-xs text-[var(--text-secondary)]">
                    {isolationModeLabel(tenant.isolationMode, locale)}
                  </td>
                  <td className="px-4 py-3.5">
                    <span
                      title={tenant.status}
                      className={`wm-pill ${statusPillClass(tenant.status)}`}
                    >
                      <span className={`wm-dot ${statusDotClass(tenant.status)}`} aria-hidden="true" />
                      {statusLabel(tenant.status, locale)}
                    </span>
                  </td>
                  <td className="px-4 py-3.5">
                    {tenant.legalHold ? (
                      <span className="wm-pill wm-pill-amber">
                        <span className="wm-dot wm-dot-amber" aria-hidden="true" />
                        {m.common.yes}
                      </span>
                    ) : (
                      <span className="text-xs text-[var(--text-muted)]">{m.common.no}</span>
                    )}
                  </td>
                  <td className="px-4 py-3.5 text-right">
                    <div className="inline-flex flex-wrap justify-end gap-1.5">
                      <button
                        type="button"
                        data-testid={`edit-tenant-btn-${tenant.slug}`}
                        onClick={() => startEdit(tenant)}
                        className="wm-btn-secondary py-1 px-2.5 text-xs"
                      >
                        {m.tenants.editButton}
                      </button>
                      {tenant.status === "ACTIVE" && (
                        <button
                          type="button"
                          onClick={() =>
                            setConfirmState({
                              title: m.tenants.confirmDecommissionTitle,
                              description: m.tenants.confirmDecommissionBody(tenant.displayName),
                              confirmLabel: m.tenants.decommissionButton,
                              onConfirm: () => executeDecommission(tenant)
                            })
                          }
                          className="wm-btn-danger py-1 px-2.5 text-xs"
                        >
                          {m.tenants.decommissionButton}
                        </button>
                      )}
                      {tenant.status === "DECOMMISSIONING" && (
                        <button
                          type="button"
                          onClick={() =>
                            setConfirmState({
                              title: m.tenants.confirmFinalizeTitle,
                              description: m.tenants.confirmFinalizeBody(tenant.displayName),
                              confirmLabel: m.tenants.finalizeDecommissionButton,
                              onConfirm: () => executeFinalizeDecommission(tenant)
                            })
                          }
                          className="wm-btn-danger-solid py-1 px-2.5 text-xs"
                        >
                          {m.tenants.finalizeDecommissionButton}
                        </button>
                      )}
                    </div>
                  </td>
                </tr>
              ))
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
