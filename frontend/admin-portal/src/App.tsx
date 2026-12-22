import { useEffect, useState, type FormEvent } from "react";
import {
  AppWindow,
  Building2,
  FlaskConical,
  Globe,
  KeyRound,
  LayoutDashboard,
  LogOut,
  ScrollText,
  ShieldAlert,
  ShieldCheck,
  Users
} from "lucide-react";
import { ApiError, apiClient } from "./api/client";
import type { AdminMeResponse } from "./api/types";
import { messages, type Locale } from "./i18n/messages";
import { ApprovalsPage } from "./pages/ApprovalsPage";
import { AppsPage } from "./pages/AppsPage";
import { AuditDlqPage } from "./pages/AuditDlqPage";
import { DashboardPage } from "./pages/DashboardPage";
import { HrmSimulatorPage } from "./pages/HrmSimulatorPage";
import { TenantsPage } from "./pages/TenantsPage";
import { UsersPage } from "./pages/UsersPage";

type NavKey =
  | "dashboard"
  | "tenants"
  | "apps"
  | "users"
  | "approvals"
  | "audit"
  | "hrm-simulator";

type SessionStatus = "loading" | "authenticated" | "unauthenticated" | "error";

const TENANT_SLUG_REGEX = /^[a-z0-9][a-z0-9-]{1,48}$/;

export function extractRealmSlugFromIssuer(issuer?: string | null): string {
  if (!issuer) {
    return "platform";
  }
  const match = issuer.match(/\/realms\/([^/]+)\/?$/);
  return match && match[1] ? match[1] : "platform";
}

export function App() {
  const [locale, setLocale] = useState<Locale>("vi");
  const [activeNav, setActiveNav] = useState<NavKey>("dashboard");
  const [currentUser, setCurrentUser] = useState<AdminMeResponse | null>(null);
  const [sessionStatus, setSessionStatus] = useState<SessionStatus>("loading");
  const [sessionError, setSessionError] = useState<string | null>(null);
  const [stepUpMaxAge, setStepUpMaxAge] = useState<number | null>(null);
  const [tenantSlugInput, setTenantSlugInput] = useState("");
  const [tenantSlugError, setTenantSlugError] = useState<string | null>(null);
  const [authErrorFromUrl] = useState(() => {
    if (typeof window === "undefined") {
      return false;
    }
    return new URLSearchParams(window.location.search).get("auth_error") === "1";
  });

  const m = messages[locale];

  useEffect(() => {
    const unsubscribe = apiClient.onStepUpRequired((maxAge) => {
      setStepUpMaxAge(maxAge);
    });
    return unsubscribe;
  }, []);

  useEffect(() => {
    let active = true;
    apiClient
      .getMe()
      .then((me) => {
        if (active) {
          setCurrentUser(me);
          setSessionStatus("authenticated");
          setSessionError(null);
        }
      })
      .catch((err) => {
        if (!active) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          setCurrentUser(null);
          setSessionStatus("unauthenticated");
          setSessionError(null);
          return;
        }
        setSessionStatus("error");
        setSessionError(err instanceof Error ? err.message : "SESSION_ERROR");
      });
    return () => {
      active = false;
    };
  }, []);

  function navigateTo(url: string) {
    if (typeof window !== "undefined") {
      window.location.assign(url);
    }
  }

  function handleStepUpReauth() {
    const realmSlug = extractRealmSlugFromIssuer(currentUser?.issuer);
    const maxAge = stepUpMaxAge ?? 900;
    navigateTo(`/oauth2/authorization/${encodeURIComponent(realmSlug)}?max_age=${maxAge}`);
  }

  function handlePlatformLogin() {
    navigateTo("/oauth2/authorization/platform");
  }

  function handleTenantLogin(e: FormEvent) {
    e.preventDefault();
    const normalized = tenantSlugInput.trim().toLowerCase();
    if (!TENANT_SLUG_REGEX.test(normalized)) {
      setTenantSlugError(m.app.loginTenantInvalid);
      return;
    }
    setTenantSlugError(null);
    navigateTo(`/oauth2/authorization/${encodeURIComponent(normalized)}`);
  }

  async function handleLogout() {
    try {
      await apiClient.logout();
    } catch {
      // Clear local session view even if session already expired
    } finally {
      setCurrentUser(null);
      setStepUpMaxAge(null);
      setSessionStatus("unauthenticated");
      setSessionError(null);
    }
  }

  const navItems: Array<{ key: NavKey; label: string; icon: typeof LayoutDashboard }> = [
    { key: "dashboard", label: m.nav.dashboard, icon: LayoutDashboard },
    { key: "tenants", label: m.nav.tenants, icon: Building2 },
    { key: "apps", label: m.nav.apps, icon: AppWindow },
    { key: "users", label: m.nav.users, icon: Users },
    { key: "approvals", label: m.nav.approvals, icon: ShieldCheck },
    { key: "audit", label: m.nav.auditDlq, icon: ScrollText },
    { key: "hrm-simulator", label: m.nav.hrmSimulator, icon: FlaskConical }
  ];

  const headerBar = (
    <header className="sticky top-0 z-30 border-b border-[#0a3860] bg-[#0f4c81] text-white shadow-xs">
      <div className="mx-auto flex max-w-[1440px] items-center justify-between gap-4 px-4 py-3 sm:px-6">
        <div className="flex items-center gap-3">
          <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-white/15 font-bold tracking-tight">
            SSO
          </div>
          <div>
            <div className="text-sm font-semibold leading-tight">{m.app.brandTitle}</div>
            <div className="text-xs text-sky-100/90">{m.app.brandSubtitle}</div>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          {currentUser && (
            <>
              <div
                data-testid="session-badge"
                className="flex items-center gap-2 rounded-lg bg-white/10 px-3 py-1.5 text-xs"
              >
                <span className="rounded bg-white/20 px-1.5 py-0.5 font-mono font-semibold">
                  {currentUser.role}
                </span>
                <span className="text-sky-100">
                  {currentUser.global
                    ? m.app.globalScope
                    : `${m.app.tenantScope}: ${currentUser.tenantId ?? "—"}`}
                </span>
                <span className="hidden text-sky-200 sm:inline">
                  ({currentUser.email ?? currentUser.subject})
                </span>
              </div>
              <button
                type="button"
                data-testid="logout-btn"
                onClick={() => void handleLogout()}
                className="inline-flex items-center gap-1.5 rounded-lg border border-white/25 bg-white/10 px-3 py-1.5 text-xs font-semibold text-white hover:bg-white/20"
              >
                <LogOut className="h-3.5 w-3.5" />
                {m.app.logout}
              </button>
            </>
          )}

          <button
            type="button"
            data-testid="locale-switcher"
            onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
            className="inline-flex items-center gap-1.5 rounded-lg border border-white/25 bg-white/10 px-3 py-1.5 text-xs font-semibold text-white hover:bg-white/20"
          >
            <Globe className="h-3.5 w-3.5" />
            {m.app.switchLang}
          </button>
        </div>
      </div>
    </header>
  );

  if (sessionStatus === "loading") {
    return (
      <div className="min-h-screen bg-[#f4f7fb] text-slate-900 flex flex-col">
        {headerBar}
        <main className="flex flex-1 items-center justify-center p-6">
          <div className="rounded-xl border border-slate-200 bg-white px-6 py-4 text-sm text-slate-600 shadow-xs">
            {m.app.loadingSession}
          </div>
        </main>
      </div>
    );
  }

  if (sessionStatus === "unauthenticated") {
    return (
      <div className="min-h-screen bg-[#f4f7fb] text-slate-900 flex flex-col">
        {headerBar}
        <main className="flex flex-1 items-center justify-center px-4 py-12">
          <section
            data-testid="login-view"
            className="w-full max-w-md rounded-2xl border border-slate-200 bg-white p-8 shadow-sm"
          >
            <div className="flex items-center gap-3">
              <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-[#e6eff8] text-[#0f4c81]">
                <KeyRound className="h-5 w-5" />
              </div>
              <div>
                <h1 className="text-lg font-semibold text-slate-900">{m.app.loginTitle}</h1>
                <p className="text-xs text-slate-500">{m.app.loginSubtitle}</p>
              </div>
            </div>

            {authErrorFromUrl && (
              <div
                role="alert"
                data-testid="login-auth-error"
                className="mt-5 rounded-lg border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-800"
              >
                {m.app.loginAuthError}
              </div>
            )}

            <button
              type="button"
              data-testid="login-platform-btn"
              onClick={handlePlatformLogin}
              className="mt-6 flex w-full items-center justify-center gap-2 rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white transition-colors hover:bg-[#0a3860]"
            >
              <ShieldCheck className="h-4 w-4" />
              {m.app.loginPlatformButton}
            </button>

            <div className="my-6 flex items-center gap-3 text-xs text-slate-400">
              <div className="h-px flex-1 bg-slate-200" />
              <span>{m.app.loginDivider}</span>
              <div className="h-px flex-1 bg-slate-200" />
            </div>

            <form onSubmit={handleTenantLogin} className="space-y-3" noValidate>
              <div>
                <label
                  htmlFor="tenant-slug-input"
                  className="block text-xs font-medium text-slate-700"
                >
                  {m.app.loginTenantLabel}
                </label>
                <input
                  id="tenant-slug-input"
                  data-testid="tenant-slug-input"
                  type="text"
                  autoComplete="organization"
                  value={tenantSlugInput}
                  onChange={(e) => {
                    setTenantSlugInput(e.target.value);
                    if (tenantSlugError) {
                      setTenantSlugError(null);
                    }
                  }}
                  placeholder={m.app.loginTenantPlaceholder}
                  className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900 placeholder:text-slate-400 focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
                />
                {tenantSlugError && (
                  <p className="mt-1 text-xs text-rose-700">{tenantSlugError}</p>
                )}
              </div>
              <button
                type="submit"
                data-testid="login-tenant-btn"
                className="flex w-full items-center justify-center gap-2 rounded-lg border border-[#0f4c81] bg-white px-4 py-2.5 text-sm font-semibold text-[#0f4c81] transition-colors hover:bg-[#e6eff8]"
              >
                <Building2 className="h-4 w-4" />
                {m.app.loginTenantButton}
              </button>
            </form>

            <p className="mt-6 rounded-lg bg-slate-50 px-3 py-2 text-[11px] leading-relaxed text-slate-500">
              {m.app.loginSecurityNote}
            </p>
          </section>
        </main>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-[#f4f7fb] text-slate-900 flex flex-col">
      {headerBar}

      {/* Step-Up MFA Re-Authentication Banner */}
      {stepUpMaxAge !== null && (
        <div
          role="alert"
          data-testid="step-up-banner"
          className="border-b border-amber-300 bg-amber-50 px-4 py-3 text-amber-950"
        >
          <div className="mx-auto flex max-w-[1440px] flex-wrap items-center justify-between gap-3">
            <div className="flex items-start gap-2.5">
              <ShieldAlert className="mt-0.5 h-5 w-5 shrink-0 text-amber-700" />
              <div>
                <div className="text-sm font-semibold">{m.app.stepUpTitle}</div>
                <p className="text-xs text-amber-900">
                  {m.app.stepUpDescription(stepUpMaxAge)}
                </p>
              </div>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                data-testid="step-up-reauth-btn"
                onClick={handleStepUpReauth}
                className="rounded-lg bg-[#0f4c81] px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-[#0a3860]"
              >
                {m.app.stepUpReauthButton}
              </button>
              <button
                type="button"
                onClick={() => setStepUpMaxAge(null)}
                className="rounded-lg border border-amber-300 bg-white px-3 py-1.5 text-xs font-medium text-amber-900 hover:bg-amber-100"
              >
                {m.app.dismiss}
              </button>
            </div>
          </div>
        </div>
      )}

      {sessionError && (
        <div className="border-b border-rose-200 bg-rose-50 px-4 py-2 text-xs text-rose-800">
          <div className="mx-auto max-w-[1440px]">
            {sessionError === "SESSION_ERROR" ? m.app.sessionError : sessionError}
          </div>
        </div>
      )}

      {/* Main Layout */}
      <div className="mx-auto flex w-full max-w-[1440px] flex-1 flex-col gap-6 px-4 py-6 sm:px-6 lg:flex-row">
        <aside className="w-full shrink-0 lg:w-64">
          <nav className="rounded-xl border border-slate-200 bg-white p-2 shadow-xs space-y-1">
            {navItems.map(({ key, label, icon: Icon }) => {
              const isActive = activeNav === key;
              return (
                <button
                  key={key}
                  type="button"
                  data-testid={`nav-${key}`}
                  onClick={() => setActiveNav(key)}
                  className={`flex w-full items-center gap-2.5 rounded-lg px-3 py-2.5 text-left text-sm font-medium transition-colors ${
                    isActive
                      ? "bg-[#0f4c81] text-white"
                      : "text-slate-700 hover:bg-[#e6eff8] hover:text-[#0f4c81]"
                  }`}
                >
                  <Icon className="h-4 w-4 shrink-0" />
                  <span>{label}</span>
                </button>
              );
            })}
          </nav>
        </aside>

        <main className="min-w-0 flex-1">
          {activeNav === "dashboard" && <DashboardPage locale={locale} />}
          {activeNav === "tenants" && <TenantsPage locale={locale} />}
          {activeNav === "apps" && <AppsPage locale={locale} currentUser={currentUser} />}
          {activeNav === "users" && <UsersPage locale={locale} currentUser={currentUser} />}
          {activeNav === "approvals" && (
            <ApprovalsPage locale={locale} currentUser={currentUser} />
          )}
          {activeNav === "audit" && <AuditDlqPage locale={locale} />}
          {activeNav === "hrm-simulator" && <HrmSimulatorPage locale={locale} />}
        </main>
      </div>
    </div>
  );
}
