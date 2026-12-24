import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { apiClient } from "../api/client";
import type { IsolationMode, TenantResponse } from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { ModalDialog } from "../components/ModalDialog";
import {
  AlertMarkIcon,
  BuildingIcon,
  PlusMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { statusPillClass } from "../components/statusStyles";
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
      setError(err instanceof Error ? err.message : "Failed to load tenants");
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
    try {
      const res = await apiClient.createTenant({
        slug: slug.trim(),
        displayName: displayName.trim(),
        isolationMode,
        initialAdminUsername: initialAdminUsername.trim(),
        initialAdminEmail: initialAdminEmail.trim()
      });
      setFeedback(`${m.tenants.approvalCreated}: ${res.operationId} (${res.approvalStatus})`);
      setShowCreate(false);
      setSlug("");
      setDisplayName("");
      setInitialAdminUsername("");
      setInitialAdminEmail("");
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create tenant");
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
      setError(err instanceof Error ? err.message : "Failed to update tenant");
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
      const res = await apiClient.decommissionTenant(tenant.id);
      setFeedback(`${m.tenants.decommissionRequested}: ${res.operationId}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to request decommission");
    }
  }

  async function executeFinalizeDecommission(tenant: TenantResponse) {
    setError(null);
    setFeedback(null);
    try {
      const res = await apiClient.finalizeDecommissionTenant(tenant.id);
      setFeedback(`${m.tenants.finalizedSuccess}: ${res.status}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to finalize decommission");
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
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[#EAEAEA] pb-5">
        <div>
          <h1 id={headingId} className="font-editorial m-0 text-3xl font-semibold text-[#111111]">
            {m.tenants.title}
          </h1>
          <p className="mt-1.5 text-sm text-[#5F5E5B]">{m.tenants.subtitle}</p>
        </div>
        <div className="flex items-center gap-2">
          <button type="button" onClick={() => void load()} className="wm-btn-secondary">
            <RefreshArrowsIcon className={`h-4 w-4 text-[#5F5E5B] ${loading ? "animate-spin" : ""}`} />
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
        <div
          role="alert"
          className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
        >
          {error}
        </div>
      )}
      {feedback && (
        <div
          role="status"
          className="rounded-md border border-[#D2E3CF] bg-[#EDF3EC] px-4 py-3 text-sm text-[#27512B]"
        >
          {feedback}
        </div>
      )}

      <ModalDialog
        open={showCreate}
        title={m.tenants.createTitle}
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
            <div
              role="alert"
              className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
            >
              {error}
            </div>
          )}
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.tenants.slug}</span>
              <input
                required
                name="slug"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={slug}
                onChange={(e) => setSlug(e.target.value)}
                placeholder="cty-moi"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.tenants.displayName}</span>
              <input
                required
                name="displayName"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="Công ty Thành viên B"
                className="wm-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.tenants.isolationMode}</span>
              <select
                name="isolationMode"
                value={isolationMode}
                onChange={(e) => setIsolationMode(e.target.value as IsolationMode)}
                className="wm-input mt-1.5 font-mono"
              >
                <option value="LOGICAL_REALM">LOGICAL_REALM</option>
                <option value="PHYSICAL_INSTANCE">PHYSICAL_INSTANCE</option>
              </select>
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#111111]">{m.tenants.initialAdminUsername}</span>
              <input
                required
                name="initialAdminUsername"
                autoCorrect="off"
                autoCapitalize="none"
                spellCheck={false}
                value={initialAdminUsername}
                onChange={(e) => setInitialAdminUsername(e.target.value)}
                placeholder="tenant-admin"
                className="wm-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[#111111]">{m.tenants.initialAdminEmail}</span>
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
                placeholder="admin@company.vn"
                className="wm-input mt-1.5"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2 border-t border-[#EAEAEA] pt-4">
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
              {m.tenants.editButton}: <span className="font-mono">{editing.slug}</span> (v
              {editing.version})
            </>
          ) : (
            m.tenants.editButton
          )
        }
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
              <div
                role="alert"
                className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
              >
                {error}
              </div>
            )}
            <div className="grid gap-4 md:grid-cols-2">
              <label className="block text-sm">
                <span className="font-medium text-[#111111]">{m.tenants.slug}</span>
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
                  className="wm-input mt-1.5 font-mono disabled:cursor-not-allowed disabled:bg-[#F5F5F4] disabled:text-[#5F5E5B]"
                />
                {editing.status !== "ACTIVE" && (
                  <span className="mt-1 block text-xs text-[#5F5E5B]">
                    {m.tenants.slugRenameOnlyActiveHint}
                  </span>
                )}
              </label>
              <label className="block text-sm">
                <span className="font-medium text-[#111111]">{m.tenants.displayName}</span>
                <input
                  required
                  name="editDisplayName"
                  data-testid="edit-tenant-displayname-input"
                  value={editDisplayName}
                  onChange={(e) => setEditDisplayName(e.target.value)}
                  className="wm-input mt-1.5"
                />
              </label>
              <label className="flex items-center gap-2.5 text-sm font-medium text-[#111111] cursor-pointer md:col-span-2">
                <input
                  type="checkbox"
                  checked={editLegalHold}
                  onChange={(e) => setEditLegalHold(e.target.checked)}
                  className="h-4 w-4 rounded border-[#D4D3CE]"
                />
                {m.common.legalHold}
              </label>
            </div>
            {editing.status === "ACTIVE" &&
              editSlug.trim() !== "" &&
              editSlug.trim() !== editing.slug && (
                <div
                  role="note"
                  data-testid="edit-tenant-slug-warning"
                  className="flex items-start gap-2.5 rounded-md border border-[#EFE0B2] bg-[#FBF3DB] px-4 py-3 text-xs text-[#7A5100]"
                >
                  <AlertMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>{m.tenants.slugRenameWarning(editing.slug, editSlug.trim())}</span>
                </div>
              )}
            <div className="flex justify-end gap-2 border-t border-[#EAEAEA] pt-4">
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
        <table className="min-w-full divide-y divide-[#EAEAEA] text-sm">
          <thead className="text-left text-xs font-medium text-[#5F5E5B]">
            <tr>
              <th scope="col" className="px-4 py-3">{m.tenants.slug}</th>
              <th scope="col" className="px-4 py-3">{m.tenants.displayName}</th>
              <th scope="col" className="px-4 py-3">{m.tenants.isolationMode}</th>
              <th scope="col" className="px-4 py-3">{m.common.status}</th>
              <th scope="col" className="px-4 py-3">{m.common.legalHold}</th>
              <th scope="col" className="px-4 py-3">{m.common.version}</th>
              <th scope="col" className="px-4 py-3 text-right">{m.common.actions}</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-[#EAEAEA]">
            {tenants.length === 0 ? (
              <tr>
                <td colSpan={7} className="px-4 py-10 text-center text-[#5F5E5B]">
                  {loading ? m.common.loading : m.common.noData}
                </td>
              </tr>
            ) : (
              tenants.map((tenant) => (
                <tr key={tenant.id} className="hover:bg-[#FBFBFA] transition-colors">
                  <th
                    scope="row"
                    className="px-4 py-3.5 text-left font-mono text-xs font-semibold text-[#111111]"
                  >
                    <div className="flex items-center gap-2">
                      <BuildingIcon className="h-3.5 w-3.5 shrink-0 text-[#5F5E5B]" />
                      {tenant.slug}
                    </div>
                  </th>
                  <td className="px-4 py-3.5 font-medium text-[#111111]">{tenant.displayName}</td>
                  <td className="px-4 py-3.5 font-mono text-xs text-[#5F5E5B]">
                    {tenant.isolationMode}
                  </td>
                  <td className="px-4 py-3.5">
                    <span className={`wm-pill ${statusPillClass(tenant.status)}`}>
                      {tenant.status}
                    </span>
                  </td>
                  <td className="px-4 py-3.5">
                    {tenant.legalHold ? (
                      <span className="wm-pill border border-[#EFE0B2] bg-[#FBF3DB] text-[#7A5100]">
                        <AlertMarkIcon className="h-3 w-3" />
                        {m.common.yes}
                      </span>
                    ) : (
                      <span className="text-xs text-[#5F5E5B]">{m.common.no}</span>
                    )}
                  </td>
                  <td className="px-4 py-3.5 font-mono text-xs text-[#5F5E5B] tabular-nums">
                    v{tenant.version}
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
                              description: m.tenants.confirmDecommissionBody(tenant.slug),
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
                              description: m.tenants.confirmFinalizeBody(tenant.slug),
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
