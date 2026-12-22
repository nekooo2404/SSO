import { type FormEvent, useCallback, useEffect, useState } from "react";
import { Building2, Edit3, Plus, RefreshCw, ShieldAlert, Trash2 } from "lucide-react";
import { apiClient } from "../api/client";
import type { IsolationMode, TenantResponse } from "../api/types";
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
          <h2 className="text-xl font-semibold text-slate-900">{m.tenants.title}</h2>
          <p className="text-sm text-slate-600">{m.tenants.subtitle}</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void load()}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
          >
            <RefreshCw className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
            {m.common.refresh}
          </button>
          <button
            type="button"
            onClick={() => setShowCreate((prev) => !prev)}
            className="inline-flex items-center gap-1.5 rounded-lg bg-[#0f4c81] px-3.5 py-2 text-sm font-medium text-white hover:bg-[#0a3860]"
          >
            <Plus className="h-4 w-4" />
            {m.tenants.createButton}
          </button>
        </div>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">
          {error}
        </div>
      )}
      {feedback && (
        <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
          {feedback}
        </div>
      )}

      {showCreate && (
        <form
          onSubmit={(e) => void handleCreate(e)}
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
        >
          <h3 className="text-base font-semibold text-slate-900">{m.tenants.createTitle}</h3>
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.tenants.slug}</span>
              <input
                required
                value={slug}
                onChange={(e) => setSlug(e.target.value)}
                placeholder="acme-vn"
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.tenants.displayName}</span>
              <input
                required
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="ACME Vietnam"
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.tenants.isolationMode}</span>
              <select
                value={isolationMode}
                onChange={(e) => setIsolationMode(e.target.value as IsolationMode)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              >
                <option value="LOGICAL_REALM">LOGICAL_REALM</option>
                <option value="PHYSICAL_INSTANCE">PHYSICAL_INSTANCE</option>
              </select>
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.tenants.initialAdminUsername}</span>
              <input
                required
                value={initialAdminUsername}
                onChange={(e) => setInitialAdminUsername(e.target.value)}
                placeholder="tenant-admin"
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm md:col-span-2">
              <span className="font-medium text-slate-700">{m.tenants.initialAdminEmail}</span>
              <input
                required
                type="email"
                value={initialAdminEmail}
                onChange={(e) => setInitialAdminEmail(e.target.value)}
                placeholder="admin@acme.vn"
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setShowCreate(false)}
              className="rounded-lg border border-slate-300 px-3.5 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              className="rounded-lg bg-[#0f4c81] px-4 py-2 text-sm font-medium text-white hover:bg-[#0a3860]"
            >
              {m.common.submit}
            </button>
          </div>
        </form>
      )}

      {editing && (
        <form
          onSubmit={(e) => void handleSaveEdit(e)}
          className="rounded-xl border border-[#0f4c81]/30 bg-white p-5 shadow-xs space-y-4"
        >
          <div className="flex items-center justify-between">
            <h3 className="text-base font-semibold text-slate-900">
              {m.tenants.editButton}: {editing.slug} (v{editing.version})
            </h3>
          </div>
          <div className="grid gap-4 md:grid-cols-2">
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.tenants.displayName}</span>
              <input
                required
                value={editDisplayName}
                onChange={(e) => setEditDisplayName(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="flex items-center gap-2 pt-6 text-sm font-medium text-slate-700">
              <input
                type="checkbox"
                checked={editLegalHold}
                onChange={(e) => setEditLegalHold(e.target.checked)}
                className="h-4 w-4 rounded border-slate-300"
              />
              {m.common.legalHold}
            </label>
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setEditing(null)}
              className="rounded-lg border border-slate-300 px-3.5 py-2 text-sm font-medium text-slate-700"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              className="rounded-lg bg-[#0f4c81] px-4 py-2 text-sm font-medium text-white hover:bg-[#0a3860]"
            >
              {m.common.save}
            </button>
          </div>
        </form>
      )}

      <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-xs">
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50 text-left text-xs font-semibold uppercase tracking-wide text-slate-500">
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
            <tbody className="divide-y divide-slate-100">
              {tenants.length === 0 ? (
                <tr>
                  <td colSpan={7} className="px-4 py-8 text-center text-slate-500">
                    {loading ? m.common.loading : m.common.noData}
                  </td>
                </tr>
              ) : (
                tenants.map((tenant) => (
                  <tr key={tenant.id} className="hover:bg-slate-50/70">
                    <td className="px-4 py-3 font-mono text-xs font-semibold text-[#0f4c81]">
                      <div className="flex items-center gap-2">
                        <Building2 className="h-4 w-4 shrink-0" />
                        {tenant.slug}
                      </div>
                    </td>
                    <td className="px-4 py-3 font-medium text-slate-900">{tenant.displayName}</td>
                    <td className="px-4 py-3 text-xs text-slate-600">{tenant.isolationMode}</td>
                    <td className="px-4 py-3">
                      <span className="inline-flex rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-semibold text-slate-800">
                        {tenant.status}
                      </span>
                    </td>
                    <td className="px-4 py-3">
                      {tenant.legalHold ? (
                        <span className="inline-flex items-center gap-1 rounded-full bg-amber-100 px-2 py-0.5 text-xs font-semibold text-amber-800">
                          <ShieldAlert className="h-3.5 w-3.5" />
                          {m.common.yes}
                        </span>
                      ) : (
                        <span className="text-xs text-slate-500">{m.common.no}</span>
                      )}
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-500">v{tenant.version}</td>
                    <td className="px-4 py-3 text-right">
                      <div className="inline-flex flex-wrap justify-end gap-1.5">
                        <button
                          type="button"
                          onClick={() => startEdit(tenant)}
                          className="inline-flex items-center gap-1 rounded-md border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
                        >
                          <Edit3 className="h-3.5 w-3.5" />
                          {m.tenants.editButton}
                        </button>
                        {tenant.status === "ACTIVE" && (
                          <button
                            type="button"
                            onClick={() => void handleDecommission(tenant)}
                            className="inline-flex items-center gap-1 rounded-md border border-rose-200 bg-rose-50 px-2.5 py-1 text-xs font-medium text-rose-700 hover:bg-rose-100"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                            {m.tenants.decommissionButton}
                          </button>
                        )}
                        {tenant.status === "DECOMMISSIONING" && (
                          <button
                            type="button"
                            onClick={() => void handleFinalizeDecommission(tenant)}
                            className="inline-flex items-center gap-1 rounded-md bg-rose-700 px-2.5 py-1 text-xs font-medium text-white hover:bg-rose-800"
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
