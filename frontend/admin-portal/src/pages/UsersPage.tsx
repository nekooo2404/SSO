import { type FormEvent, useCallback, useEffect, useState } from "react";
import {
  Edit3,
  KeyRound,
  Lock,
  LogOut,
  Plus,
  RefreshCw,
  ShieldAlert,
  Trash2
} from "lucide-react";
import { apiClient } from "../api/client";
import type { AdminMeResponse, TenantResponse, UserResponse } from "../api/types";
import { messages, type Locale } from "../i18n/messages";

interface UsersPageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

export function UsersPage({ locale, currentUser }: UsersPageProps) {
  const m = messages[locale];
  const [users, setUsers] = useState<UserResponse[]>([]);
  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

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

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [userList, tenantList] = await Promise.all([
        apiClient.listUsers(),
        apiClient.listTenants().catch(() => [])
      ]);
      setUsers(userList);
      setTenants(tenantList);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load users");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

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
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to create local user");
    }
  }

  function startEditLocal(user: UserResponse) {
    if (user.identitySource !== "LOCAL") {
      return;
    }
    setEditingUser(user);
    setEditEmail(user.email);
    const parts = user.fullName.trim().split(/\s+/);
    setEditFirstName(parts[0] ?? "");
    setEditLastName(parts.slice(1).join(" ") || parts[0] || "");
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
        lastName: editLastName.trim(),
        expectedVersion: editingUser.version
      });
      setEditingUser(null);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to update local user");
    }
  }

  async function runAction(action: () => Promise<unknown>, successMessage: string) {
    setError(null);
    setFeedback(null);
    try {
      await action();
      setFeedback(successMessage);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "User action failed");
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-xl font-semibold text-slate-900">{m.users.title}</h2>
          <p className="text-sm text-slate-600">{m.users.subtitle}</p>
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
            {m.users.createLocalButton}
          </button>
        </div>
      </div>

      <div className="flex items-start gap-2.5 rounded-lg border border-[#0f4c81]/20 bg-[#e6eff8] px-4 py-3 text-xs text-[#0a3860]">
        <Lock className="mt-0.5 h-4 w-4 shrink-0" />
        <span>{m.users.hrmNotice}</span>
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
          onSubmit={(e) => void handleCreateLocal(e)}
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
        >
          <h3 className="text-base font-semibold text-slate-900">{m.users.createLocalTitle}</h3>
          <div className="grid gap-4 md:grid-cols-3">
            {currentUser?.global && (
              <label className="block text-sm">
                <span className="font-medium text-slate-700">{m.common.tenant}</span>
                <select
                  required
                  value={tenantId}
                  onChange={(e) => setTenantId(e.target.value)}
                  className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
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
              <span className="font-medium text-slate-700">{m.users.employeeCode}</span>
              <input
                required
                value={employeeCode}
                onChange={(e) => setEmployeeCode(e.target.value)}
                placeholder="EXT-010"
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.users.email}</span>
              <input
                required
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.users.firstName}</span>
              <input
                required
                value={firstName}
                onChange={(e) => setFirstName(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.users.lastName}</span>
              <input
                required
                value={lastName}
                onChange={(e) => setLastName(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setShowCreate(false)}
              className="rounded-lg border border-slate-300 px-3.5 py-2 text-sm font-medium text-slate-700"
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

      {editingUser && (
        <form
          onSubmit={(e) => void handleSaveLocal(e)}
          className="rounded-xl border border-[#0f4c81]/30 bg-white p-5 shadow-xs space-y-4"
        >
          <h3 className="text-base font-semibold text-slate-900">
            {m.users.editProfileTitle}: {editingUser.employeeCode}
          </h3>
          <div className="grid gap-4 md:grid-cols-3">
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.users.email}</span>
              <input
                required
                type="email"
                value={editEmail}
                onChange={(e) => setEditEmail(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.users.firstName}</span>
              <input
                required
                value={editFirstName}
                onChange={(e) => setEditFirstName(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-slate-700">{m.users.lastName}</span>
              <input
                required
                value={editLastName}
                onChange={(e) => setEditLastName(e.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => setEditingUser(null)}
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
                <th className="px-4 py-3">{m.users.employeeCode}</th>
                <th className="px-4 py-3">{m.users.fullName}</th>
                <th className="px-4 py-3">{m.users.source}</th>
                <th className="px-4 py-3">{m.common.status}</th>
                <th className="px-4 py-3">{m.common.legalHold}</th>
                <th className="px-4 py-3 text-right">{m.common.actions}</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {users.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-8 text-center text-slate-500">
                    {loading ? m.common.loading : m.common.noData}
                  </td>
                </tr>
              ) : (
                users.map((user) => {
                  const isHrm = user.identitySource === "HRM";
                  const isLocal = user.identitySource === "LOCAL";
                  return (
                    <tr
                      key={user.id}
                      data-testid={`user-row-${user.employeeCode}`}
                      className="hover:bg-slate-50/70"
                    >
                      <td className="px-4 py-3 font-mono text-xs font-semibold text-slate-800">
                        {user.employeeCode}
                      </td>
                      <td className="px-4 py-3">
                        <div className="font-medium text-slate-900">{user.fullName}</div>
                        <div className="text-xs text-slate-500">{user.email}</div>
                      </td>
                      <td className="px-4 py-3">
                        {isHrm ? (
                          <span
                            data-testid="badge-hrm-readonly"
                            className="inline-flex items-center gap-1 rounded-full bg-[#e6eff8] px-2.5 py-0.5 text-xs font-semibold text-[#0f4c81]"
                          >
                            <Lock className="h-3 w-3" />
                            {m.users.hrmReadOnlyBadge}
                          </span>
                        ) : isLocal ? (
                          <span
                            data-testid="badge-local-editable"
                            className="inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2.5 py-0.5 text-xs font-semibold text-emerald-800"
                          >
                            {m.users.localEditableBadge}
                          </span>
                        ) : (
                          <span className="inline-flex rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-semibold text-slate-700">
                            {user.identitySource}
                          </span>
                        )}
                      </td>
                      <td className="px-4 py-3">
                        <span className="inline-flex rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-semibold text-slate-800">
                          {user.status}
                        </span>
                      </td>
                      <td className="px-4 py-3">
                        <button
                          type="button"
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
                          className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                            user.legalHold
                              ? "bg-amber-100 text-amber-900"
                              : "bg-slate-100 text-slate-600 hover:bg-slate-200"
                          }`}
                        >
                          <ShieldAlert className="h-3 w-3" />
                          {user.legalHold ? m.common.yes : m.common.no}
                        </button>
                      </td>
                      <td className="px-4 py-3 text-right">
                        <div className="inline-flex flex-wrap justify-end gap-1.5">
                          {isLocal && (
                            <button
                              type="button"
                              data-testid={`edit-profile-btn-${user.employeeCode}`}
                              onClick={() => startEditLocal(user)}
                              className="inline-flex items-center gap-1 rounded-md border border-slate-300 bg-white px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
                            >
                              <Edit3 className="h-3.5 w-3.5" />
                              {m.users.editProfile}
                            </button>
                          )}
                          <button
                            type="button"
                            data-testid={`revoke-sessions-btn-${user.employeeCode}`}
                            onClick={() =>
                              void runAction(
                                () => apiClient.revokeUserSessions(user.id),
                                m.users.sessionsRevoked
                              )
                            }
                            className="inline-flex items-center gap-1 rounded-md border border-slate-300 bg-white px-2 py-1 text-xs font-medium text-slate-700 hover:bg-slate-100"
                          >
                            <LogOut className="h-3.5 w-3.5" />
                            {m.users.revokeSessions}
                          </button>
                          <button
                            type="button"
                            data-testid={`reset-mfa-btn-${user.employeeCode}`}
                            onClick={() =>
                              void runAction(
                                () => apiClient.resetUserMfa(user.id),
                                m.users.mfaReset
                              )
                            }
                            className="inline-flex items-center gap-1 rounded-md border border-amber-300 bg-amber-50 px-2 py-1 text-xs font-medium text-amber-900 hover:bg-amber-100"
                          >
                            <KeyRound className="h-3.5 w-3.5" />
                            {m.users.resetMfa}
                          </button>
                          {user.status !== "DELETING" && user.status !== "DELETED" && (
                            <button
                              type="button"
                              onClick={() =>
                                void runAction(
                                  () => apiClient.requestUserDelete(user.id),
                                  m.users.deleteRequested
                                )
                              }
                              className="inline-flex items-center gap-1 rounded-md border border-rose-200 bg-rose-50 px-2 py-1 text-xs font-medium text-rose-700 hover:bg-rose-100"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                              {m.users.requestDelete}
                            </button>
                          )}
                          {user.status === "DELETING" && (
                            <button
                              type="button"
                              onClick={() =>
                                void runAction(
                                  () => apiClient.finalizeUserDelete(user.id),
                                  m.users.finalizeDelete
                                )
                              }
                              className="rounded-md bg-rose-700 px-2 py-1 text-xs font-medium text-white hover:bg-rose-800"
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
      </div>
    </div>
  );
}
