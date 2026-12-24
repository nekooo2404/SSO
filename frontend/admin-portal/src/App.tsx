import { useCallback, useEffect, useState, type FormEvent } from "react";
import { ApiError, apiClient } from "./api/client";
import type { AdminMeResponse } from "./api/types";
import {
  AlertMarkIcon,
  AppGridIcon,
  ApprovalCheckIcon,
  BuildingIcon,
  CheckMarkIcon,
  CloseMarkIcon,
  DirectoryUsersIcon,
  GlobeMarkIcon,
  KeyMarkIcon,
  LedgerScrollIcon,
  LockMarkIcon,
  LogoutDoorIcon,
  MenuLinesIcon,
  OverviewIcon,
  ShieldMarkIcon,
  SimulatorFlaskIcon
} from "./components/Icons";
import { messages, type Locale } from "./i18n/messages";
import { ApprovalsPage } from "./pages/ApprovalsPage";
import { AppsPage } from "./pages/AppsPage";
import { AuditDlqPage } from "./pages/AuditDlqPage";
import { DashboardPage } from "./pages/DashboardPage";
import { HrmSimulatorPage } from "./pages/HrmSimulatorPage";
import { TenantsPage } from "./pages/TenantsPage";
import { UsersPage } from "./pages/UsersPage";

export type NavKey =
  | "dashboard"
  | "tenants"
  | "apps"
  | "users"
  | "approvals"
  | "audit"
  | "hrm-simulator";

const VALID_NAV_KEYS: readonly NavKey[] = [
  "dashboard",
  "tenants",
  "apps",
  "users",
  "approvals",
  "audit",
  "hrm-simulator"
];

type SessionStatus = "loading" | "authenticated" | "unauthenticated" | "error";

const TENANT_SLUG_REGEX = /^[a-z0-9][a-z0-9-]{1,48}$/;

export function extractRealmSlugFromIssuer(issuer?: string | null): string {
  if (!issuer) {
    return "platform";
  }
  const match = issuer.match(/\/realms\/([^/]+)\/?$/);
  return match && match[1] ? match[1] : "platform";
}

function readNavFromHash(): NavKey {
  if (typeof window === "undefined") {
    return "dashboard";
  }
  const raw = window.location.hash.replace(/^#\/?/, "").split("?")[0];
  return (VALID_NAV_KEYS as readonly string[]).includes(raw) ? (raw as NavKey) : "dashboard";
}

export function App() {
  const [locale, setLocale] = useState<Locale>("vi");
  const [activeNav, setActiveNav] = useState<NavKey>(() => readNavFromHash());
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
    if (typeof document !== "undefined") {
      document.documentElement.lang = locale;
    }
  }, [locale]);

  useEffect(() => {
    if (typeof window === "undefined") {
      return;
    }
    const onHashChange = () => {
      setActiveNav(readNavFromHash());
    };
    window.addEventListener("hashchange", onHashChange);
    return () => window.removeEventListener("hashchange", onHashChange);
  }, []);

  const selectNav = useCallback((key: NavKey) => {
    setActiveNav(key);
    setMobileNavOpen(false);
    if (typeof window !== "undefined") {
      const targetHash = `#/${key}`;
      if (window.location.hash !== targetHash) {
        window.history.pushState(null, "", targetHash);
      }
    }
  }, []);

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
    heading: string;
    items: Array<{ key: NavKey; label: string; icon: typeof OverviewIcon }>;
  }> = [
    {
      id: "core",
      heading: m.app.navCoreGroup,
      items: [
        { key: "dashboard", label: m.nav.dashboard, icon: OverviewIcon },
        { key: "approvals", label: m.nav.approvals, icon: ApprovalCheckIcon }
      ]
    },
    {
      id: "directory",
      heading: m.app.navDirectoryGroup,
      items: [
        { key: "tenants", label: m.nav.tenants, icon: BuildingIcon },
        { key: "apps", label: m.nav.apps, icon: AppGridIcon },
        { key: "users", label: m.nav.users, icon: DirectoryUsersIcon }
      ]
    },
    {
      id: "governance",
      heading: m.app.navGovernanceGroup,
      items: [
        { key: "audit", label: m.nav.auditDlq, icon: LedgerScrollIcon },
        { key: "hrm-simulator", label: m.nav.hrmSimulator, icon: SimulatorFlaskIcon }
      ]
    }
  ];

  const headerBar = (
    <header className="sticky top-0 z-30 border-b border-[#EAEAEA] bg-[#FFFFFF]/95 backdrop-blur-xs text-[#111111]">
      <div className="mx-auto flex max-w-[1400px] items-center justify-between gap-3 px-4 py-3 sm:px-6">
        <div className="flex min-w-0 items-center gap-3">
          {currentUser && (
            <button
              type="button"
              onClick={() => setMobileNavOpen((prev) => !prev)}
              aria-label={m.app.toggleNavigation}
              aria-expanded={mobileNavOpen}
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-md border border-[#EAEAEA] bg-[#FFFFFF] text-[#111111] hover:bg-[#F2F1ED] lg:hidden cursor-pointer"
            >
              {mobileNavOpen ? <CloseMarkIcon className="h-4 w-4" /> : <MenuLinesIcon className="h-4 w-4" />}
            </button>
          )}

          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-md border border-[#EAEAEA] bg-[#F7F6F3] text-[#111111]">
            <ShieldMarkIcon className="h-4 w-4" />
          </div>
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold leading-tight text-[#111111]">
              {m.app.brandTitle}
            </div>
            <div className="truncate text-xs text-[#5F5E5B]">{m.app.brandSubtitle}</div>
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-end gap-2">
          {currentUser && (
            <>
              <div
                data-testid="session-badge"
                className="flex items-center gap-2 rounded-md border border-[#EAEAEA] bg-[#F7F6F3] px-2.5 py-1.5 text-xs"
              >
                <span className="wm-pill border border-[#C2E2F7] bg-[#E1F3FE] text-[#185882] font-mono">
                  {currentUser.role}
                </span>
                <span className="hidden text-[#2F3437] sm:inline">
                  {currentUser.global
                    ? m.app.globalScope
                    : `${m.app.tenantScope}: ${currentUser.tenantId ?? "—"}`}
                </span>
                <span className="hidden text-[#5F5E5B] md:inline">
                  ({currentUser.email ?? currentUser.subject})
                </span>
              </div>
              <button
                type="button"
                data-testid="logout-btn"
                onClick={() => void handleLogout()}
                className="wm-btn-secondary py-1.5 px-3 text-xs"
              >
                <LogoutDoorIcon className="h-3.5 w-3.5 text-[#5F5E5B]" />
                {m.app.logout}
              </button>
            </>
          )}

          <button
            type="button"
            data-testid="locale-switcher"
            onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
            className="wm-btn-secondary py-1.5 px-2.5 text-xs font-semibold"
          >
            <GlobeMarkIcon className="h-3.5 w-3.5 text-[#5F5E5B]" />
            {m.app.switchLang}
          </button>
        </div>
      </div>
    </header>
  );

  if (sessionStatus === "loading") {
    return (
      <div className="min-h-screen bg-[#F7F6F3] text-[#2F3437] flex flex-col">
        {headerBar}
        <main className="mx-auto flex w-full max-w-[1400px] flex-1 flex-col gap-8 px-4 py-8 sm:px-6 lg:flex-row">
          <div className="hidden w-56 shrink-0 space-y-2 lg:block">
            <div className="wm-skeleton h-8 w-full" />
            <div className="wm-skeleton h-8 w-full" />
            <div className="wm-skeleton h-8 w-full" />
            <div className="wm-skeleton h-8 w-4/5" />
          </div>
          <div className="flex-1 space-y-6">
            <p className="m-0 text-sm text-[#5F5E5B]" role="status">
              {m.app.loadingSession}
            </p>
            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
              <div className="wm-skeleton h-28 w-full" />
              <div className="wm-skeleton h-28 w-full" />
              <div className="wm-skeleton h-28 w-full" />
              <div className="wm-skeleton h-28 w-full" />
            </div>
            <div className="wm-skeleton h-56 w-full" />
          </div>
        </main>
      </div>
    );
  }

  if (sessionStatus === "unauthenticated") {
    return (
      <div className="min-h-screen bg-[#F7F6F3] text-[#2F3437] flex flex-col">
        {headerBar}
        <main className="flex flex-1 items-center justify-center px-4 py-12 sm:px-6">
          <section
            data-testid="login-view"
            className="wm-enter grid w-full max-w-[880px] grid-cols-1 overflow-hidden rounded-[10px] border border-[#EAEAEA] bg-[#FFFFFF] lg:grid-cols-[minmax(0,330px)_minmax(0,1fr)]"
          >
            {/* Left Editorial Security Rail */}
            <div className="flex flex-col justify-between gap-6 border-b border-[#EAEAEA] bg-[#FBFBFA] p-6 sm:p-8 lg:border-b-0 lg:border-r">
              <div className="space-y-6">
                <div className="flex items-center gap-3">
                  <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-md border border-[#EAEAEA] bg-[#FFFFFF] text-[#111111]">
                    <KeyMarkIcon className="h-4 w-4" />
                  </div>
                  <div>
                    <div className="text-sm font-semibold text-[#111111]">{m.app.brandTitle}</div>
                    <div className="text-xs text-[#5F5E5B]">{m.app.brandSubtitle}</div>
                  </div>
                </div>

                <div className="border-t border-[#EAEAEA] pt-5 space-y-3">
                  <div className="text-xs font-semibold text-[#111111]">
                    {m.app.loginPostureTitle}
                  </div>
                  <ul className="m-0 list-none space-y-2.5 p-0 text-xs leading-relaxed text-[#5F5E5B]">
                    <li className="flex items-start gap-2.5">
                      <CheckMarkIcon className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#27512B]" />
                      <span>{m.app.loginPostureOidc}</span>
                    </li>
                    <li className="flex items-start gap-2.5">
                      <CheckMarkIcon className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#27512B]" />
                      <span>{m.app.loginPostureSod}</span>
                    </li>
                    <li className="flex items-start gap-2.5">
                      <CheckMarkIcon className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#27512B]" />
                      <span>{m.app.loginPostureMfa}</span>
                    </li>
                  </ul>
                </div>
              </div>

              <div className="flex items-start gap-2 border-t border-[#EAEAEA] pt-4 text-xs leading-relaxed text-[#5F5E5B]">
                <LockMarkIcon className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#27512B]" />
                <span>{m.app.loginSecurityNote}</span>
              </div>
            </div>

            {/* Right Sign-In Column */}
            <div className="bg-[#FFFFFF] p-6 sm:p-8 lg:p-10">
              <h1 className="font-editorial m-0 text-2xl font-semibold text-[#111111]">
                {m.app.loginTitle}
              </h1>
              <p className="mt-2 text-sm leading-relaxed text-[#5F5E5B]">
                {m.app.loginSubtitle}
              </p>

              {authErrorFromUrl && (
                <div
                  role="alert"
                  data-testid="login-auth-error"
                  className="mt-5 rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-3.5 py-2.5 text-xs text-[#8F2624]"
                >
                  {m.app.loginAuthError}
                </div>
              )}

              <button
                type="button"
                data-testid="login-platform-btn"
                onClick={handlePlatformLogin}
                className="wm-btn-primary mt-6 w-full py-2.5"
              >
                <ShieldMarkIcon className="h-4 w-4" />
                {m.app.loginPlatformButton}
              </button>

              <div className="my-6 flex items-center gap-3 text-xs text-[#5F5E5B]">
                <div className="h-px flex-1 bg-[#EAEAEA]" />
                <span>{m.app.loginDivider}</span>
                <div className="h-px flex-1 bg-[#EAEAEA]" />
              </div>

              <form onSubmit={handleTenantLogin} className="space-y-4" noValidate>
                <div>
                  <label
                    htmlFor="tenant-slug-input"
                    className="mb-1.5 block text-xs font-medium text-[#111111]"
                  >
                    {m.app.loginTenantLabel}
                  </label>
                  <input
                    id="tenant-slug-input"
                    name="tenantSlug"
                    data-testid="tenant-slug-input"
                    type="text"
                    autoComplete="organization"
                    autoCorrect="off"
                    autoCapitalize="none"
                    spellCheck={false}
                    aria-invalid={tenantSlugError ? "true" : undefined}
                    aria-describedby={tenantSlugError ? "tenant-slug-error" : undefined}
                    value={tenantSlugInput}
                    onChange={(e) => {
                      setTenantSlugInput(e.target.value);
                      if (tenantSlugError) {
                        setTenantSlugError(null);
                      }
                    }}
                    placeholder={m.app.loginTenantPlaceholder}
                    className="wm-input font-mono"
                  />
                  {tenantSlugError && (
                    <p
                      id="tenant-slug-error"
                      role="alert"
                      className="mt-1.5 text-xs text-[#8F2624]"
                    >
                      {tenantSlugError}
                    </p>
                  )}
                </div>
                <button
                  type="submit"
                  data-testid="login-tenant-btn"
                  className="wm-btn-secondary w-full py-2.5"
                >
                  <BuildingIcon className="h-4 w-4 text-[#5F5E5B]" />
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
    <div className="min-h-screen bg-[#F7F6F3] text-[#2F3437] flex flex-col">
      {headerBar}

      {/* Step-Up MFA Re-Authentication Banner */}
      {stepUpMaxAge !== null && (
        <div
          role="alert"
          data-testid="step-up-banner"
          className="border-b border-[#EFE0B2] bg-[#FBF3DB] px-4 py-3 text-[#7A5100]"
        >
          <div className="mx-auto flex max-w-[1400px] flex-wrap items-center justify-between gap-3">
            <div className="flex items-start gap-2.5">
              <AlertMarkIcon className="mt-0.5 h-5 w-5 shrink-0 text-[#7A5100]" />
              <div>
                <div className="text-sm font-semibold text-[#111111]">{m.app.stepUpTitle}</div>
                <p className="m-0 text-xs text-[#7A5100] tabular-nums">
                  {m.app.stepUpDescription(stepUpMaxAge)}
                </p>
              </div>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                data-testid="step-up-reauth-btn"
                onClick={handleStepUpReauth}
                className="wm-btn-primary py-1.5 px-3.5 text-xs"
              >
                {m.app.stepUpReauthButton}
              </button>
              <button
                type="button"
                onClick={() => setStepUpMaxAge(null)}
                className="wm-btn-secondary py-1.5 px-3 text-xs"
              >
                {m.app.dismiss}
              </button>
            </div>
          </div>
        </div>
      )}

      {sessionError && (
        <div
          role="alert"
          className="border-b border-[#F5CFD1] bg-[#FDEBEC] px-4 py-2.5 text-xs text-[#8F2624]"
        >
          <div className="mx-auto max-w-[1400px]">
            {sessionError === "SESSION_ERROR" ? m.app.sessionError : sessionError}
          </div>
        </div>
      )}

      {/* Main Workspace Layout: quiet left navigation rail + crisp content column */}
      <div className="mx-auto flex w-full max-w-[1400px] flex-1 flex-col gap-8 px-4 py-7 sm:px-6 lg:flex-row">
        <aside className={`${mobileNavOpen ? "block" : "hidden"} w-full shrink-0 lg:block lg:w-56`}>
          <nav
            aria-label="Primary navigation"
            className="space-y-5 lg:sticky lg:top-[4.75rem]"
          >
            {navGroups.map((group) => (
              <div key={group.id} className="space-y-1">
                <div className="px-2.5 text-[11px] font-medium text-[#5F5E5B]">
                  {group.heading}
                </div>
                <ul className="m-0 list-none space-y-0.5 p-0">
                  {group.items.map(({ key, label, icon: Icon }) => {
                    const isActive = activeNav === key;
                    return (
                      <li key={key}>
                        <a
                          href={`#/${key}`}
                          data-testid={`nav-${key}`}
                          aria-current={isActive ? "page" : undefined}
                          onClick={(e) => {
                            e.preventDefault();
                            selectNav(key);
                          }}
                          className={`flex w-full items-center gap-2.5 rounded-md px-2.5 py-2 text-sm transition-colors no-underline ${
                            isActive
                              ? "bg-[#111111] font-medium text-[#FFFFFF]"
                              : "font-normal text-[#2F3437] hover:bg-[#EAE9E4] hover:text-[#111111]"
                          }`}
                        >
                          <Icon
                            className={`h-4 w-4 shrink-0 ${
                              isActive ? "text-[#FFFFFF]" : "text-[#5F5E5B]"
                            }`}
                          />
                          <span className="truncate">{label}</span>
                        </a>
                      </li>
                    );
                  })}
                </ul>
              </div>
            ))}
          </nav>
        </aside>

        <main className="min-w-0 flex-1 max-w-[1080px]">
          {activeNav === "dashboard" && (
            <DashboardPage locale={locale} onNavigate={selectNav} />
          )}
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
