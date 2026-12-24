import { type FormEvent, useCallback, useEffect, useState } from "react";
import { Building2, Edit3, Plus, RefreshCw, ShieldAlert, Trash2 } from "lucide-react";
import { apiClient } from "../api/client";
import type { IsolationMode, TenantResponse } from "../api/types";
import { statusPillClass } from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface TenantsPageProps {
  locale: Locale;
}

export function TenantsPage({ locale }: TenantsPageProps) {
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

  const [editing, setEditing] = useState<TenantResponse | null>(null);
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
    setEditing(tenant);
    setEditDisplayName(tenant.displayName);
    setEditLegalHold(tenant.legalHold);
  }

  async function handleSaveEdit(e: FormEvent) {
    e.preventDefault();
    if (!editing) return;
    setError(null);
    setFeedback(null);
    try {
      await apiClient.updateTenant(editing.id, {
        displayName: editDisplayName.trim(),
        legalHold: editLegalHold,
        expectedVersion: editing.version
      });
      setFeedback(m.tenants.updatedSuccess);
      setEditing(null);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to update tenant");
    }
  }

  async function handleDecommission(tenant: TenantResponse) {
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

  async function handleFinalizeDecommission(tenant: TenantResponse) {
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

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-[#eef2f8]">{m.tenants.title}</h2>
          <p className="mt-0.5 text-sm text-[#9fb0c9]">{m.tenants.subtitle}</p>
        </div>
        <div className="flex items-center gap-2">
          <button type="button" onClick={() => void load()} className="obs-btn-secondary">
            <RefreshCw className={`h-4 w-4 text-[#9fb0c9] ${loading ? "animate-spin" : ""}`} />
            {m.common.refresh}
          </button>
          <button
            type="button"
            onClick={() => setShowCreate((prev) => !prev)}
            className="obs-btn-primary"
          >
            <Plus className="h-4 w-4" />
            {m.tenants.createButton}
          </button>
        </div>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-lg border border-rose-500/35 bg-rose-500/12 px-4 py-3 text-sm text-rose-200"
        >
          {error}
        </div>
      )}
      {feedback && (
        <div className="rounded-lg border border-emerald-500/35 bg-emerald-500/12 px-4 py-3 text-sm text-emerald-200">
          {feedback}
        </div>
      )}

      {showCreate && (
        <form
          onSubmit={(e) => void handleCreate(e)}
          className="rounded-xl border border-[#2d4061] bg-[#131b2b] p-5 space-y-4"
        >
          <h3 className="text-base font-semibold text-[#eef2f8]">{m.tenants.createTitle}</h3>
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.tenants.slug}</span>
              <input
                required
                value={slug}
                onChange={(e) => setSlug(e.target.value)}
                placeholder="acme-vn"
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.tenants.displayName}</span>
              <input
                required
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="ACME Vietnam"
                className="obs-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.tenants.isolationMode}</span>
              <select
                value={isolationMode}
                onChange={(e) => setIsolationMode(e.target.value as IsolationMode)}
                className="obs-input mt-1.5"
              >
                <option value="LOGICAL_REALM">LOGICAL_REALM</option>
                <option value="PHYSICAL_INSTANCE">PHYSICAL_INSTANCE</option>
              </select>
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.tenants.initialAdminUsername}</span>
              <input
                required
                value={initialAdminUsername}
                onChange={(e) => setInitialAdminUsername(e.target.value)}
                placeholder="tenant-admin"
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-[#dbe4f3]">{m.tenants.initialAdminEmail}</span>
              <input
                required
                type="email"
                value={initialAdminEmail}
                onChange={(e) => setInitialAdminEmail(e.target.value)}
                placeholder="admin@acme.vn"
                className="obs-input mt-1.5"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2 border-t border-[#1e2b42] pt-4">
            <button type="button" onClick={() => setShowCreate(false)} className="obs-btn-secondary">
              {m.common.cancel}
            </button>
            <button type="submit" className="obs-btn-primary">
              {m.common.submit}
            </button>
          </div>
        </form>
      )}

      {editing && (
        <form
          onSubmit={(e) => void handleSaveEdit(e)}
          className="rounded-xl border border-[#3b82f6]/40 bg-[#131b2b] p-5 space-y-4"
        >
          <div className="flex items-center justify-between">
            <h3 className="text-base font-semibold text-[#eef2f8] tabular-nums">
              {m.tenants.editButton}: {editing.slug} (v{editing.version})
            </h3>
          </div>
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.tenants.displayName}</span>
              <input
                required
                value={editDisplayName}
                onChange={(e) => setEditDisplayName(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
            <label className="flex items-center gap-2.5 pt-6 text-sm font-medium text-[#dbe4f3] cursor-pointer">
              <input
                type="checkbox"
                checked={editLegalHold}
                onChange={(e) => setEditLegalHold(e.target.checked)}
                className="h-4 w-4 rounded border-[#2d4061] bg-[#0b101b] accent-[#3b82f6]"
              />
              {m.common.legalHold}
            </label>
          </div>
          <div className="flex justify-end gap-2 border-t border-[#1e2b42] pt-4">
            <button type="button" onClick={() => setEditing(null)} className="obs-btn-secondary">
              {m.common.cancel}
            </button>
            <button type="submit" className="obs-btn-primary">
              {m.common.save}
            </button>
          </div>
        </form>
      )}

      <div className="overflow-hidden rounded-xl border border-[#1e2b42] bg-[#131b2b]">
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-[#1e2b42] text-sm">
            <thead className="bg-[#0e1420] text-left text-xs font-medium text-[#9fb0c9]">
              <tr>
                <th className="px-4 py-3">{m.tenants.slug}</th>
                <th className="px-4 py-3">{m.tenants.displayName}</th>
                <th className="px-4 py-3">{m.tenants.isolationMode}</th>
                <th className="px-4 py-3">{m.common.status}</th>
                <th className="px-4 py-3">{m.common.legalHold}</th>
                <th className="px-4 py-3">{m.common.version}</th>
                <th className="px-4 py-3 text-right">{m.common.actions}</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1e2b42]/70">
              {tenants.length === 0 ? (
                <tr>
                  <td colSpan={7} className="px-4 py-8 text-center text-[#9fb0c9]">
                    {loading ? m.common.loading : m.common.noData}
                  </td>
                </tr>
              ) : (
                tenants.map((tenant) => (
                  <tr key={tenant.id} className="hover:bg-[#192438]/60 transition-colors">
                    <td className="px-4 py-3 font-mono text-xs font-semibold text-[#60a5fa]">
                      <div className="flex items-center gap-2">
                        <Building2 className="h-4 w-4 shrink-0 text-[#7f93b0]" />
                        {tenant.slug}
                      </div>
                    </td>
                    <td className="px-4 py-3 font-medium text-[#eef2f8]">{tenant.displayName}</td>
                    <td className="px-4 py-3 font-mono text-xs text-[#9fb0c9]">
                      {tenant.isolationMode}
                    </td>
                    <td className="px-4 py-3">
                      <span
                        className={`inline-flex rounded-full px-2.5 py-0.5 text-xs font-semibold ${statusPillClass(
                          tenant.status
                        )}`}
                      >
                        {tenant.status}
                      </span>
                    </td>
                    <td className="px-4 py-3">
                      {tenant.legalHold ? (
                        <span className="inline-flex items-center gap-1 rounded-full border border-amber-500/30 bg-amber-500/15 px-2.5 py-0.5 text-xs font-semibold text-amber-300">
                          <ShieldAlert className="h-3.5 w-3.5" />
                          {m.common.yes}
                        </span>
                      ) : (
                        <span className="text-xs text-[#7f93b0]">{m.common.no}</span>
                      )}
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-[#9fb0c9] tabular-nums">
                      v{tenant.version}
                    </td>
                    <td className="px-4 py-3 text-right">
                      <div className="inline-flex flex-wrap justify-end gap-1.5">
                        <button
                          type="button"
                          onClick={() => startEdit(tenant)}
                          className="inline-flex items-center gap-1 rounded-md border border-[#2d4061] bg-[#0e1420] px-2.5 py-1 text-xs font-medium text-[#dbe4f3] hover:bg-[#192438] transition-colors cursor-pointer"
                        >
                          <Edit3 className="h-3.5 w-3.5" />
                          {m.tenants.editButton}
                        </button>
                        {tenant.status === "ACTIVE" && (
                          <button
                            type="button"
                            onClick={() => void handleDecommission(tenant)}
                            className="inline-flex items-center gap-1 rounded-md border border-rose-500/35 bg-rose-500/12 px-2.5 py-1 text-xs font-medium text-rose-300 hover:bg-rose-500/20 transition-colors cursor-pointer"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                            {m.tenants.decommissionButton}
                          </button>
                        )}
                        {tenant.status === "DECOMMISSIONING" && (
                          <button
                            type="button"
                            onClick={() => void handleFinalizeDecommission(tenant)}
                            className="inline-flex items-center gap-1 rounded-md bg-rose-600 px-2.5 py-1 text-xs font-medium text-white hover:bg-rose-500 transition-colors cursor-pointer"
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
      </div>
    </div>
  );
}
