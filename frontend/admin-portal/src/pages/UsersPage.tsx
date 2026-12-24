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
import { statusPillClass } from "../components/statusStyles";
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
          <h2 className="text-xl font-semibold tracking-tight text-[#eef2f8]">{m.users.title}</h2>
          <p className="mt-0.5 text-sm text-[#9fb0c9]">{m.users.subtitle}</p>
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
            {m.users.createLocalButton}
          </button>
        </div>
      </div>

      <div className="flex items-start gap-2.5 rounded-lg border border-sky-500/30 bg-sky-500/10 px-4 py-3 text-xs leading-relaxed text-sky-200">
        <Lock className="mt-0.5 h-4 w-4 shrink-0 text-[#60a5fa]" />
        <span>{m.users.hrmNotice}</span>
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
          onSubmit={(e) => void handleCreateLocal(e)}
          className="rounded-xl border border-[#2d4061] bg-[#131b2b] p-5 space-y-4"
        >
          <h3 className="text-base font-semibold text-[#eef2f8]">{m.users.createLocalTitle}</h3>
          <div className="grid gap-4 md:grid-cols-3">
            {currentUser?.global && (
              <label className="block text-sm">
                <span className="font-medium text-[#dbe4f3]">{m.common.tenant}</span>
                <select
                  required
                  value={tenantId}
                  onChange={(e) => setTenantId(e.target.value)}
                  className="obs-input mt-1.5"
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
              <span className="font-medium text-[#dbe4f3]">{m.users.employeeCode}</span>
              <input
                required
                value={employeeCode}
                onChange={(e) => setEmployeeCode(e.target.value)}
                placeholder="EXT-010"
                className="obs-input mt-1.5 font-mono"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.users.email}</span>
              <input
                required
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.users.firstName}</span>
              <input
                required
                value={firstName}
                onChange={(e) => setFirstName(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.users.lastName}</span>
              <input
                required
                value={lastName}
                onChange={(e) => setLastName(e.target.value)}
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

      {editingUser && (
        <form
          onSubmit={(e) => void handleSaveLocal(e)}
          className="rounded-xl border border-[#3b82f6]/40 bg-[#131b2b] p-5 space-y-4"
        >
          <h3 className="text-base font-semibold text-[#eef2f8]">
            {m.users.editProfileTitle}: <span className="font-mono">{editingUser.employeeCode}</span>
          </h3>
          <div className="grid gap-4 md:grid-cols-3">
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.users.email}</span>
              <input
                required
                type="email"
                value={editEmail}
                onChange={(e) => setEditEmail(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.users.firstName}</span>
              <input
                required
                value={editFirstName}
                onChange={(e) => setEditFirstName(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
            <label className="block text-sm">
              <span className="font-medium text-[#dbe4f3]">{m.users.lastName}</span>
              <input
                value={editLastName}
                onChange={(e) => setEditLastName(e.target.value)}
                className="obs-input mt-1.5"
              />
            </label>
          </div>
          <div className="flex justify-end gap-2 border-t border-[#1e2b42] pt-4">
            <button
              type="button"
              onClick={() => setEditingUser(null)}
              className="obs-btn-secondary"
            >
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
                <th className="px-4 py-3">{m.users.employeeCode}</th>
                <th className="px-4 py-3">{m.users.fullName}</th>
                <th className="px-4 py-3">{m.users.source}</th>
                <th className="px-4 py-3">{m.common.status}</th>
                <th className="px-4 py-3">{m.common.legalHold}</th>
                <th className="px-4 py-3 text-right">{m.common.actions}</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1e2b42]/70">
              {users.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-8 text-center text-[#9fb0c9]">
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
                      className="hover:bg-[#192438]/60 transition-colors"
                    >
                      <td className="px-4 py-3 font-mono text-xs font-semibold text-[#dbe4f3] tabular-nums">
                        {user.employeeCode}
                      </td>
                      <td className="px-4 py-3">
                        <div className="font-medium text-[#eef2f8]">{user.fullName}</div>
                        <div className="text-xs text-[#9fb0c9]">{user.email}</div>
                      </td>
                      <td className="px-4 py-3">
                        {isHrm ? (
                          <span
                            data-testid="badge-hrm-readonly"
                            className="inline-flex items-center gap-1 rounded-full border border-sky-500/30 bg-sky-500/15 px-2.5 py-0.5 text-xs font-semibold text-sky-300"
                          >
                            <Lock className="h-3 w-3" />
                            {m.users.hrmReadOnlyBadge}
                          </span>
                        ) : isLocal ? (
                          <span
                            data-testid="badge-local-editable"
                            className="inline-flex items-center gap-1 rounded-full border border-emerald-500/30 bg-emerald-500/15 px-2.5 py-0.5 text-xs font-semibold text-emerald-300"
                          >
                            {m.users.localEditableBadge}
                          </span>
                        ) : (
                          <span className="inline-flex rounded-full border border-[#2d4061] bg-[#192438] px-2.5 py-0.5 text-xs font-semibold text-[#dbe4f3]">
                            {user.identitySource}
                          </span>
                        )}
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={`inline-flex rounded-full px-2.5 py-0.5 text-xs font-semibold ${statusPillClass(
                            user.status
                          )}`}
                        >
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
                          className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-xs font-semibold transition-colors cursor-pointer ${
                            user.legalHold
                              ? "border border-amber-500/35 bg-amber-500/15 text-amber-300 hover:bg-amber-500/25"
                              : "border border-[#2d4061] bg-[#0e1420] text-[#9fb0c9] hover:bg-[#192438] hover:text-[#eef2f8]"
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
                              className="inline-flex items-center gap-1 rounded-md border border-[#2d4061] bg-[#0e1420] px-2 py-1 text-xs font-medium text-[#dbe4f3] hover:bg-[#192438] transition-colors cursor-pointer"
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
                            className="inline-flex items-center gap-1 rounded-md border border-[#2d4061] bg-[#0e1420] px-2 py-1 text-xs font-medium text-[#dbe4f3] hover:bg-[#192438] transition-colors cursor-pointer"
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
                            className="inline-flex items-center gap-1 rounded-md border border-amber-500/35 bg-amber-500/12 px-2 py-1 text-xs font-medium text-amber-200 hover:bg-amber-500/20 transition-colors cursor-pointer"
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
                              className="inline-flex items-center gap-1 rounded-md border border-rose-500/35 bg-rose-500/12 px-2 py-1 text-xs font-medium text-rose-300 hover:bg-rose-500/20 transition-colors cursor-pointer"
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
                              className="rounded-md bg-rose-600 px-2 py-1 text-xs font-medium text-white hover:bg-rose-500 transition-colors cursor-pointer"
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
