import { useEffect, useState, type FormEvent } from "react";
import {
  AppWindow,
  Building2,
  Check,
  FlaskConical,
  Globe,
  KeyRound,
  LayoutDashboard,
  Lock,
  LogOut,
  Menu,
  ScrollText,
  Shield,
  ShieldAlert,
  ShieldCheck,
  Users,
  X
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
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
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
      setMobileNavOpen(false);
    }
  }

  const navGroups: Array<{
    id: string;
    items: Array<{ key: NavKey; label: string; icon: typeof LayoutDashboard }>;
  }> = [
    {
      id: "core",
      items: [{ key: "dashboard", label: m.nav.dashboard, icon: LayoutDashboard }]
    },
    {
      id: "directory",
      items: [
        { key: "tenants", label: m.nav.tenants, icon: Building2 },
        { key: "apps", label: m.nav.apps, icon: AppWindow },
        { key: "users", label: m.nav.users, icon: Users }
      ]
    },
    {
      id: "governance",
      items: [
        { key: "approvals", label: m.nav.approvals, icon: ShieldCheck },
        { key: "audit", label: m.nav.auditDlq, icon: ScrollText },
        { key: "hrm-simulator", label: m.nav.hrmSimulator, icon: FlaskConical }
      ]
    }
  ];

  const headerBar = (
    <header className="sticky top-0 z-30 border-b border-[#1e2b42] bg-[#0e1420] text-[#eef2f8]">
      <div className="mx-auto flex max-w-[1440px] items-center justify-between gap-3 px-4 py-3 sm:px-6">
        <div className="flex items-center gap-3 min-w-0">
          {currentUser && (
            <button
              type="button"
              onClick={() => setMobileNavOpen((prev) => !prev)}
              aria-label="Toggle navigation"
              aria-expanded={mobileNavOpen}
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-[#2d4061] bg-[#131b2b] text-[#dbe4f3] hover:bg-[#192438] lg:hidden cursor-pointer"
            >
              {mobileNavOpen ? <X className="h-4 w-4" /> : <Menu className="h-4 w-4" />}
            </button>
          )}

          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-[#2d4061] bg-[#131b2b] text-[#60a5fa]">
            <Shield className="h-4 w-4" />
          </div>
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold leading-tight text-[#eef2f8]">
              {m.app.brandTitle}
            </div>
            <div className="truncate text-xs text-[#9fb0c9]">{m.app.brandSubtitle}</div>
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-end gap-2">
          {currentUser && (
            <>
              <div
                data-testid="session-badge"
                className="flex items-center gap-2 rounded-lg border border-[#1e2b42] bg-[#0b101b] px-2.5 py-1.5 text-xs"
              >
                <span className="rounded border border-sky-500/30 bg-sky-500/15 px-1.5 py-0.5 font-mono text-[11px] font-semibold text-sky-300">
                  {currentUser.role}
                </span>
                <span className="text-[#dbe4f3] hidden sm:inline">
                  {currentUser.global
                    ? m.app.globalScope
                    : `${m.app.tenantScope}: ${currentUser.tenantId ?? "—"}`}
                </span>
                <span className="hidden text-[#9fb0c9] md:inline">
                  ({currentUser.email ?? currentUser.subject})
                </span>
              </div>
              <button
                type="button"
                data-testid="logout-btn"
                onClick={() => void handleLogout()}
                className="inline-flex items-center gap-1.5 rounded-lg border border-[#2d4061] bg-[#131b2b] px-3 py-1.5 text-xs font-medium text-[#eef2f8] hover:bg-[#192438] hover:border-[#415a85] transition-colors cursor-pointer"
              >
                <LogOut className="h-3.5 w-3.5 text-[#9fb0c9]" />
                {m.app.logout}
              </button>
            </>
          )}

          <button
            type="button"
            data-testid="locale-switcher"
            onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
            className="inline-flex items-center gap-1.5 rounded-lg border border-[#2d4061] bg-[#131b2b] px-3 py-1.5 text-xs font-semibold text-[#eef2f8] hover:bg-[#192438] hover:border-[#415a85] transition-colors cursor-pointer"
          >
            <Globe className="h-3.5 w-3.5 text-[#60a5fa]" />
            {m.app.switchLang}
          </button>
        </div>
      </div>
    </header>
  );

  if (sessionStatus === "loading") {
    return (
      <div className="min-h-screen bg-[#090d16] text-[#eef2f8] flex flex-col">
        {headerBar}
        <main className="mx-auto flex w-full max-w-[1440px] flex-1 flex-col gap-6 px-4 py-8 sm:px-6 lg:flex-row">
          <div className="hidden w-60 shrink-0 space-y-2 lg:block">
            <div className="obs-skeleton h-9 w-full" />
            <div className="obs-skeleton h-9 w-full" />
            <div className="obs-skeleton h-9 w-full" />
            <div className="obs-skeleton h-9 w-4/5" />
          </div>
          <div className="flex-1 space-y-5">
            <div className="flex items-center gap-3 text-sm text-[#9fb0c9]">
              <span className="inline-block h-2 w-2 rounded-full bg-[#60a5fa]" aria-hidden="true" />
              <span>{m.app.loadingSession}</span>
            </div>
            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
              <div className="obs-skeleton h-28 w-full" />
              <div className="obs-skeleton h-28 w-full" />
              <div className="obs-skeleton h-28 w-full" />
              <div className="obs-skeleton h-28 w-full" />
            </div>
            <div className="obs-skeleton h-64 w-full" />
          </div>
        </main>
      </div>
    );
  }

  if (sessionStatus === "unauthenticated") {
    return (
      <div className="min-h-screen bg-[#090d16] text-[#eef2f8] flex flex-col">
        {headerBar}
        <main className="flex flex-1 items-center justify-center px-4 py-10 sm:px-6">
          <section
            data-testid="login-view"
            className="grid w-full max-w-[900px] grid-cols-1 overflow-hidden rounded-2xl border border-[#1e2b42] bg-[#0e1420] shadow-[0_24px_60px_-24px_rgba(0,0,0,0.75)] lg:grid-cols-[minmax(0,350px)_minmax(0,1fr)]"
          >
            {/* Left Security Posture Column */}
            <div className="flex flex-col justify-between gap-6 border-b border-[#1e2b42] bg-[#0b101b] p-6 sm:p-8 lg:border-b-0 lg:border-r">
              <div className="space-y-6">
                <div className="flex items-center gap-3">
                  <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-[#2d4061] bg-[#131b2b] text-[#60a5fa]">
                    <KeyRound className="h-5 w-5" />
                  </div>
                  <div>
                    <div className="text-sm font-semibold text-[#eef2f8]">{m.app.brandTitle}</div>
                    <div className="text-xs text-[#9fb0c9]">{m.app.brandSubtitle}</div>
                  </div>
                </div>

                <ul className="space-y-3 border-t border-[#1e2b42] pt-5 text-xs leading-relaxed text-[#9fb0c9] list-none m-0 p-0">
                  <li className="flex items-start gap-2.5">
                    <Check className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#60a5fa]" />
                    <span>OIDC + PKCE (S256) · Server-side BFF Session</span>
                  </li>
                  <li className="flex items-start gap-2.5">
                    <Check className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#60a5fa]" />
                    <span>Maker-Checker 4-Eyes Separation of Duties</span>
                  </li>
                  <li className="flex items-start gap-2.5">
                    <Check className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#60a5fa]" />
                    <span>Step-Up MFA Enforcement &amp; Immutable Audit Trail</span>
                  </li>
                </ul>
              </div>

              <div className="flex items-start gap-2 border-t border-[#1e2b42] pt-4 text-[11px] leading-relaxed text-[#9fb0c9]">
                <Lock className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-400" />
                <span>{m.app.loginSecurityNote}</span>
              </div>
            </div>

            {/* Right Sign-In Column */}
            <div className="bg-[#131b2b] p-6 sm:p-8 lg:p-9">
              <h1 className="text-xl font-semibold tracking-tight text-[#eef2f8]">
                {m.app.loginTitle}
              </h1>
              <p className="mt-1.5 text-sm leading-relaxed text-[#9fb0c9]">
                {m.app.loginSubtitle}
              </p>

              {authErrorFromUrl && (
                <div
                  role="alert"
                  data-testid="login-auth-error"
                  className="mt-5 rounded-lg border border-rose-500/35 bg-rose-500/12 px-3.5 py-2.5 text-xs text-rose-200"
                >
                  {m.app.loginAuthError}
                </div>
              )}

              <button
                type="button"
                data-testid="login-platform-btn"
                onClick={handlePlatformLogin}
                className="obs-btn-primary mt-6 w-full py-2.5"
              >
                <ShieldCheck className="h-4 w-4" />
                {m.app.loginPlatformButton}
              </button>

              <div className="my-6 flex items-center gap-3 text-xs text-[#7f93b0]">
                <div className="h-px flex-1 bg-[#1e2b42]" />
                <span>{m.app.loginDivider}</span>
                <div className="h-px flex-1 bg-[#1e2b42]" />
              </div>

              <form onSubmit={handleTenantLogin} className="space-y-3.5" noValidate>
                <div>
                  <label
                    htmlFor="tenant-slug-input"
                    className="block text-xs font-medium text-[#dbe4f3] mb-1.5"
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
                    className="obs-input font-mono"
                  />
                  {tenantSlugError && (
                    <p className="mt-1.5 text-xs text-rose-300">{tenantSlugError}</p>
                  )}
                </div>
                <button
                  type="submit"
                  data-testid="login-tenant-btn"
                  className="obs-btn-secondary w-full py-2.5"
                >
                  <Building2 className="h-4 w-4 text-[#60a5fa]" />
                  {m.app.loginTenantButton}
                </button>
              </form>
            </div>
          </section>
        </main>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-[#090d16] text-[#eef2f8] flex flex-col">
      {headerBar}

      {/* Step-Up MFA Re-Authentication Banner */}
      {stepUpMaxAge !== null && (
        <div
          role="alert"
          data-testid="step-up-banner"
          className="border-b border-amber-500/35 bg-amber-950/50 px-4 py-3 text-amber-100"
        >
          <div className="mx-auto flex max-w-[1440px] flex-wrap items-center justify-between gap-3">
            <div className="flex items-start gap-2.5">
              <ShieldAlert className="mt-0.5 h-5 w-5 shrink-0 text-amber-400" />
              <div>
                <div className="text-sm font-semibold text-amber-100">{m.app.stepUpTitle}</div>
                <p className="text-xs text-amber-200/90 tabular-nums">
                  {m.app.stepUpDescription(stepUpMaxAge)}
                </p>
              </div>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                data-testid="step-up-reauth-btn"
                onClick={handleStepUpReauth}
                className="obs-btn-primary py-1.5 px-3.5 text-xs"
              >
                {m.app.stepUpReauthButton}
              </button>
              <button
                type="button"
                onClick={() => setStepUpMaxAge(null)}
                className="rounded-lg border border-amber-500/40 bg-transparent px-3 py-1.5 text-xs font-medium text-amber-200 hover:bg-amber-500/15 transition-colors cursor-pointer"
              >
                {m.app.dismiss}
              </button>
            </div>
          </div>
        </div>
      )}

      {sessionError && (
        <div className="border-b border-rose-500/35 bg-rose-950/40 px-4 py-2.5 text-xs text-rose-200">
          <div className="mx-auto max-w-[1440px]">
            {sessionError === "SESSION_ERROR" ? m.app.sessionError : sessionError}
          </div>
        </div>
      )}

      {/* Main Layout */}
      <div className="mx-auto flex w-full max-w-[1440px] flex-1 flex-col gap-6 px-4 py-6 sm:px-6 lg:flex-row">
        <aside className={`${mobileNavOpen ? "block" : "hidden"} w-full shrink-0 lg:block lg:w-60`}>
          <nav
            aria-label="Primary navigation"
            className="rounded-xl border border-[#1e2b42] bg-[#0e1420] p-2 divide-y divide-[#1e2b42]"
          >
            {navGroups.map((group) => (
              <div key={group.id} className="space-y-1 py-1.5 first:pt-0 last:pb-0">
                {group.items.map(({ key, label, icon: Icon }) => {
                  const isActive = activeNav === key;
                  return (
                    <button
                      key={key}
                      type="button"
                      data-testid={`nav-${key}`}
                      onClick={() => {
                        setActiveNav(key);
                        setMobileNavOpen(false);
                      }}
                      className={`flex w-full items-center gap-2.5 rounded-lg px-3 py-2 text-left text-sm font-medium transition-colors cursor-pointer ${
                        isActive
                          ? "bg-[#2563eb] text-white"
                          : "text-[#9fb0c9] hover:bg-[#192438] hover:text-[#eef2f8]"
                      }`}
                    >
                      <Icon
                        className={`h-4 w-4 shrink-0 ${
                          isActive ? "text-white" : "text-[#7f93b0]"
                        }`}
                      />
                      <span className="truncate">{label}</span>
                    </button>
                  );
                })}
              </div>
            ))}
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
