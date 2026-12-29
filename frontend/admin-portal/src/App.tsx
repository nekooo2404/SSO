import { Component, useCallback, useEffect, useState, type ErrorInfo, type FormEvent, type ReactNode } from "react";
import { ApiError, apiClient } from "./api/client";
import type { AdminMeResponse } from "./api/types";
import {
  AlertMarkIcon,
  AppGridIcon,
  ApprovalCheckIcon,
  BuildingIcon,
  CheckMarkIcon,
  DirectoryUsersIcon,
  GlobeMarkIcon,
  LedgerScrollIcon,
  LogoutDoorIcon,
  MenuLinesIcon,
  MoonIcon,
  OverviewIcon,
  ShieldMarkIcon,
  SunIcon
} from "./components/Icons";
import { QtsBrandMark } from "./components/QtsBrandMark";
import { ModalDialog } from "./components/ModalDialog";
import { PwaInstallBanner } from "./components/PwaInstallBanner";
import { roleLabel } from "./components/statusStyles";
import { messages, type Locale } from "./i18n/messages";
import { ApprovalsPage } from "./pages/ApprovalsPage";
import { AppsPage } from "./pages/AppsPage";
import { AuditDlqPage } from "./pages/AuditDlqPage";
import { DashboardPage } from "./pages/DashboardPage";
import { GovernancePage } from "./pages/GovernancePage";
import { SecurityCenterPage } from "./pages/SecurityCenterPage";
import { TenantsPage } from "./pages/TenantsPage";
import { TrustStatusPage } from "./pages/TrustStatusPage";
import { UsersPage } from "./pages/UsersPage";
import { WorkspaceLauncherPage } from "./pages/WorkspaceLauncherPage";

export type NavKey =
  | "launcher"
  | "dashboard"
  | "tenants"
  | "governance"
  | "apps"
  | "users"
  | "approvals"
  | "audit"
  | "security";

const VALID_NAV_KEYS: readonly NavKey[] = [
  "launcher",
  "dashboard",
  "tenants",
  "governance",
  "apps",
  "users",
  "approvals",
  "audit",
  "security"
];

function isPublicTrustLocation(): boolean {
  if (typeof window === "undefined") {
    return false;
  }
  const p = window.location.pathname.replace(/\/+$/, "").toLowerCase();
  const h = window.location.hash.toLowerCase();
  return p === "/trust" || p === "/status" || h === "#/trust" || h === "#/status";
}

type SessionStatus = "loading" | "authenticated" | "unauthenticated" | "error";
type ThemeMode = "light" | "dark";

export const REMEMBERED_COMPANY_ID_KEY = "qts_sso_company_id";

function readRememberedCompanyId(): string {
  if (typeof window === "undefined") {
    return "";
  }
  try {
    return (window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY) ?? "").trim();
  } catch {
    return "";
  }
}

function saveRememberedCompanyId(value: string): void {
  if (typeof window === "undefined") {
    return;
  }
  const normalized = value.trim();
  try {
    if (normalized && normalized.toLowerCase() !== "platform") {
      window.localStorage.setItem(REMEMBERED_COMPANY_ID_KEY, normalized);
    } else {
      window.localStorage.removeItem(REMEMBERED_COMPANY_ID_KEY);
    }
  } catch {
    // Ignore storage quota or private-mode restrictions
  }
}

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

function resolveNavForUser(raw: NavKey, user: AdminMeResponse | null): NavKey {
  if (!user) {
    return raw;
  }
  if (user.persona === "EMPLOYEE" || user.persona === "APP_ADMIN") {
    return raw === "security" ? "security" : "launcher";
  }
  if (!user.global && (raw === "tenants" || raw === "apps" || raw === "audit")) {
    return "governance";
  }
  return raw;
}

class PageErrorBoundary extends Component<
  { resetKey: string; locale: Locale; children: ReactNode },
  { hasError: boolean; message: string }
> {
  state = { hasError: false, message: "" };

  static getDerivedStateFromError(error: Error) {
    return { hasError: true, message: error?.message || "Unexpected rendering error" };
  }

  componentDidUpdate(prevProps: { resetKey: string }) {
    if (prevProps.resetKey !== this.props.resetKey && this.state.hasError) {
      this.setState({ hasError: false, message: "" });
    }
  }

  componentDidCatch(_error: Error, _info: ErrorInfo) {
    // Error captured by UI fallback so the shell & bottom navigation remain usable
  }

  render() {
    if (this.state.hasError) {
      return (
        <div role="alert" className="wm-card p-6 space-y-3">
          <div className="text-base font-semibold text-[var(--text-primary)]">
            {this.props.locale === "vi"
              ? "Không thể hiển thị mục này"
              : "Unable to display this section"}
          </div>
          <p className="m-0 text-xs text-[var(--text-secondary)]">{this.state.message}</p>
          <button
            type="button"
            onClick={() => this.setState({ hasError: false, message: "" })}
            className="wm-btn-secondary text-xs"
          >
            {this.props.locale === "vi" ? "Thử tải lại" : "Retry"}
          </button>
        </div>
      );
    }
    return this.props.children;
  }
}

export function App() {
  const [locale, setLocale] = useState<Locale>("vi");
  const [theme, setTheme] = useState<ThemeMode>("light");
  const [activeNav, setActiveNav] = useState<NavKey>(() => readNavFromHash());
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [currentUser, setCurrentUser] = useState<AdminMeResponse | null>(null);
  const [sessionStatus, setSessionStatus] = useState<SessionStatus>("loading");
  const [sessionError, setSessionError] = useState<string | null>(null);
  const [stepUpMaxAge, setStepUpMaxAge] = useState<number | null>(null);
  const [stepUpRequiredAcr, setStepUpRequiredAcr] = useState<string>("urn:qts:loa:2");

  const [companyId, setCompanyId] = useState<string>(() => readRememberedCompanyId());
  const [wasRemembered, setWasRemembered] = useState<boolean>(() => readRememberedCompanyId() !== "");
  const [discoveryNotice, setDiscoveryNotice] = useState<string | null>(null);
  const [discovering, setDiscovering] = useState(false);

  const [publicTrustView, setPublicTrustView] = useState<boolean>(() => isPublicTrustLocation());
  const [helpOpen, setHelpOpen] = useState(false);

  const [authErrorCode] = useState<string | null>(() => {
    if (typeof window === "undefined") {
      return null;
    }
    const raw = new URLSearchParams(window.location.search).get("auth_error");
    return raw && raw.trim() !== "" ? raw.trim() : null;
  });
  const authErrorFromUrl = authErrorCode !== null;

  const [loggedOutFromUrl] = useState(() => {
    if (typeof window === "undefined") {
      return false;
    }
    return new URLSearchParams(window.location.search).get("logged_out") === "1";
  });

  const m = messages[locale];

  useEffect(() => {
    if (typeof document !== "undefined") {
      document.documentElement.lang = locale;
    }
  }, [locale]);

  useEffect(() => {
    if (typeof document !== "undefined") {
      document.documentElement.setAttribute("data-theme", theme);
    }
  }, [theme]);

  useEffect(() => {
    if (typeof window === "undefined") {
      return;
    }
    const onHashChange = () => {
      setPublicTrustView(isPublicTrustLocation());
      setActiveNav(resolveNavForUser(readNavFromHash(), currentUser));
    };
    window.addEventListener("hashchange", onHashChange);
    window.addEventListener("popstate", onHashChange);
    return () => {
      window.removeEventListener("hashchange", onHashChange);
      window.removeEventListener("popstate", onHashChange);
    };
  }, [currentUser]);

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
    const unsubscribe = apiClient.onStepUpRequired((maxAge, requiredAcr) => {
      setStepUpMaxAge(maxAge);
      setStepUpRequiredAcr(requiredAcr ?? "urn:qts:loa:2");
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
          const authenticatedRealm = extractRealmSlugFromIssuer(me.issuer);
          if (authenticatedRealm && authenticatedRealm !== "platform") {
            saveRememberedCompanyId(authenticatedRealm);
            setCompanyId(authenticatedRealm);
            setWasRemembered(true);
          }
          let postAuthNav: NavKey | null = null;
          try {
            const storedNav = window.sessionStorage.getItem("qts_post_auth_nav");
            if (storedNav && (VALID_NAV_KEYS as readonly string[]).includes(storedNav)) {
              postAuthNav = storedNav as NavKey;
            }
            window.sessionStorage.removeItem("qts_post_auth_nav");
          } catch {
            // Ignore storage restrictions
          }
          const resolvedNav = resolveNavForUser(postAuthNav ?? readNavFromHash(), me);
          setActiveNav(resolvedNav);
          if (postAuthNav && typeof window !== "undefined") {
            window.history.replaceState(null, "", `#/${resolvedNav}`);
          }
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
    const acr = stepUpRequiredAcr || "urn:qts:loa:2";
    navigateTo(
      `/oauth2/authorization/${encodeURIComponent(realmSlug)}?max_age=${maxAge}&acr_values=${encodeURIComponent(acr)}`
    );
  }

  async function handleUnifiedLogin(e: FormEvent) {
    e.preventDefault();
    setDiscoveryNotice(null);
    const normalized = companyId.trim();
    const promptSuffix = loggedOutFromUrl ? "?prompt=login" : "";

    // Email Domain Discovery: corporate email routes directly to the matching Enterprise realm
    if (normalized.includes("@")) {
      setDiscovering(true);
      try {
        const res = await apiClient.discoverByEmail(normalized);
        if (res.matched && res.tenantSlug) {
          saveRememberedCompanyId(res.tenantSlug);
          setCompanyId(res.tenantSlug);
          setWasRemembered(true);
          navigateTo(`/oauth2/authorization/${encodeURIComponent(res.tenantSlug)}${promptSuffix}`);
          return;
        }
        setDiscoveryNotice(
          locale === "vi"
            ? "Email này không gắn tên miền doanh nghiệp tự động. Vui lòng nhập ID doanh nghiệp để tiếp tục."
            : "This email is not linked to an automatic enterprise domain. Enter your Company ID to continue."
        );
      } catch {
        setDiscoveryNotice(
          locale === "vi"
            ? "Không thể nhận diện tự động tên miền. Vui lòng nhập Mã công ty."
            : "Could not resolve email domain automatically. Please enter your Company ID."
        );
      } finally {
        setDiscovering(false);
      }
      return;
    }

    const lowered = normalized.toLowerCase();
    if (lowered === "superadmin" || lowered === "platform") {
      saveRememberedCompanyId("");
      setWasRemembered(false);
      navigateTo(`/oauth2/authorization/platform${promptSuffix}`);
      return;
    }

    saveRememberedCompanyId(normalized);
    setWasRemembered(normalized !== "");
    const target = normalized || "platform";
    navigateTo(`/oauth2/authorization/${encodeURIComponent(target)}${promptSuffix}`);
  }

  function handleClearCompanyId() {
    setCompanyId("");
    setWasRemembered(false);
    saveRememberedCompanyId("");
  }

  async function handleLogout() {
    let ssoLogoutUrl: string | null = null;
    try {
      const res = await apiClient.logout();
      if (res && typeof res.ssoLogoutUrl === "string" && res.ssoLogoutUrl.trim() !== "") {
        ssoLogoutUrl = res.ssoLogoutUrl.trim();
      }
    } catch {
      // Clear local session view even if session already expired
    } finally {
      setCurrentUser(null);
      setStepUpMaxAge(null);
      setSessionStatus("unauthenticated");
      setSessionError(null);
      setMobileNavOpen(false);
    }
    if (ssoLogoutUrl) {
      navigateTo(ssoLogoutUrl);
    }
  }

  const isEndUserPersona =
    currentUser?.persona === "EMPLOYEE" || currentUser?.persona === "APP_ADMIN";
  const isGlobalScope = Boolean(currentUser?.global);

  const navGroups: Array<{
    id: string;
    heading: string;
    items: Array<{ key: NavKey; label: string; icon: typeof OverviewIcon }>;
  }> = isEndUserPersona
    ? [
        {
          id: "workspace",
          heading: locale === "vi" ? "Không gian làm việc" : "Workspace",
          items: [
            {
              key: "launcher",
              label: locale === "vi" ? "Ứng dụng của tôi" : "My Apps",
              icon: AppGridIcon
            },
            {
              key: "security",
              label: locale === "vi" ? "Bảo mật cá nhân" : "My Security",
              icon: ShieldMarkIcon
            }
          ]
        }
      ]
    : isGlobalScope
      ? [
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
              { key: "governance", label: m.nav.governance, icon: ShieldMarkIcon },
              { key: "apps", label: m.nav.apps, icon: AppGridIcon },
              { key: "users", label: m.nav.users, icon: DirectoryUsersIcon }
            ]
          },
          {
            id: "governance",
            heading: m.app.navGovernanceGroup,
            items: [
              { key: "audit", label: m.nav.auditDlq, icon: LedgerScrollIcon },
              {
                key: "security",
                label: locale === "vi" ? "Bảo mật cá nhân" : "My Security",
                icon: ShieldMarkIcon
              }
            ]
          }
        ]
      : [
          {
            id: "workspace",
            heading: locale === "vi" ? "Doanh nghiệp" : "Enterprise",
            items: [
              {
                key: "launcher",
                label: locale === "vi" ? "Ứng dụng của tôi" : "My Apps",
                icon: AppGridIcon
              },
              { key: "governance", label: m.nav.governance, icon: ShieldMarkIcon },
              { key: "users", label: m.nav.users, icon: DirectoryUsersIcon },
              { key: "approvals", label: m.nav.approvals, icon: ApprovalCheckIcon },
              {
                key: "security",
                label: locale === "vi" ? "Bảo mật cá nhân" : "My Security",
                icon: ShieldMarkIcon
              }
            ]
          }
        ];

  if (publicTrustView) {
    return (
      <TrustStatusPage
        locale={locale}
        theme={theme}
        onToggleTheme={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
        onToggleLocale={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
        onBackToPortal={() => {
          setPublicTrustView(false);
          if (typeof window !== "undefined") {
            window.history.pushState(null, "", "/");
          }
        }}
      />
    );
  }

  if (sessionStatus === "loading") {
    return (
      <div className="ws-shell">
        <aside className="ws-rail hidden lg:flex">
          <div className="px-3 py-5 space-y-6">
            <div className="flex items-center gap-2.5 px-2">
              <QtsBrandMark size={34} />
              <div className="min-w-0">
                <div className="truncate text-sm font-semibold leading-tight text-[var(--text-primary)]">
                  {m.app.brandTitle}
                </div>
                <div className="truncate text-xs text-[var(--text-secondary)]">
                  {m.app.brandSubtitle}
                </div>
              </div>
            </div>
            <div className="space-y-2 px-2">
              <div className="wm-skeleton h-8 w-full" />
              <div className="wm-skeleton h-8 w-full" />
              <div className="wm-skeleton h-8 w-full" />
              <div className="wm-skeleton h-8 w-4/5" />
            </div>
          </div>
        </aside>
        <main className="mx-auto w-full max-w-[1160px] flex-1 space-y-6 px-5 py-8 sm:px-8 lg:px-10">
          <p className="m-0 text-sm text-[var(--text-secondary)]" role="status">
            {m.app.loadingSession}
          </p>
          <div className="wm-skeleton h-16 w-full" />
          <div className="wm-skeleton h-28 w-full" />
          <div className="wm-skeleton h-52 w-full" />
        </main>
      </div>
    );
  }

  if (sessionStatus === "unauthenticated") {
    const hasCompanyId = companyId.trim() !== "";
    return (
      <div className="auth-shell">
        <aside className="auth-brand-panel" aria-label={m.app.brandTitle}>
          <svg
            aria-hidden="true"
            viewBox="0 0 420 820"
            preserveAspectRatio="xMidYMid slice"
            fill="none"
            className="auth-brand-arcs"
          >
            <circle cx="380" cy="720" r="320" stroke="currentColor" strokeWidth="1" />
            <circle cx="380" cy="720" r="220" stroke="currentColor" strokeWidth="1" />
            <circle cx="380" cy="720" r="120" stroke="currentColor" strokeWidth="1" />
            <path
              d="M-40 180C90 120 210 155 310 260C365 318 405 385 440 460"
              stroke="currentColor"
              strokeWidth="1"
            />
          </svg>

          <div className="auth-brand-content flex items-center justify-between gap-3">
            <div className="flex min-w-0 items-center gap-2.5">
              <QtsBrandMark size={32} />
              <div className="min-w-0">
                <div className="truncate text-sm font-semibold leading-tight tracking-tight text-[var(--text-primary)]">
                  {m.app.brandTitle}
                </div>
                <div className="truncate text-xs text-[var(--text-secondary)]">{m.app.brandSubtitle}</div>
              </div>
            </div>
            {/* Single compact mobile header controls (< lg) */}
            <div className="flex shrink-0 items-center gap-1.5 lg:hidden">
              <button
                type="button"
                aria-label={m.app.themeToggleLabel}
                onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
                className="ws-rail-btn h-10 w-10 p-0 text-[var(--text-primary)]"
              >
                {theme === "light" ? <MoonIcon className="h-4 w-4" /> : <SunIcon className="h-4 w-4" />}
              </button>
              <button
                type="button"
                aria-label={m.app.switchLang}
                onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
                className="ws-rail-btn h-10 px-2.5 text-xs font-semibold text-[var(--text-primary)]"
              >
                {m.app.switchLang}
              </button>
            </div>
          </div>

          <div className="auth-brand-content hidden lg:block max-w-[34ch] my-auto py-10">
            <div className="mb-5 h-0.5 w-9 rounded-full bg-[var(--accent-primary)]/40" aria-hidden="true" />
            <h2 className="m-0 text-[1.375rem] font-medium leading-[1.35] tracking-[-0.02em] text-[var(--text-primary)] [text-wrap:balance]">
              {m.app.loginBrandHeadline}
            </h2>
            <p className="mt-3.5 mb-0 text-[0.84375rem] leading-relaxed text-[var(--text-secondary)]">
              {m.app.loginBrandDescription}
            </p>
          </div>

          <div className="auth-brand-content hidden lg:flex items-center justify-between gap-3 text-xs text-[var(--text-secondary)]">
            <span>{m.app.loginFooterHint}</span>
            <a
              href="/trust"
              data-testid="login-trust-link"
              onClick={(e) => {
                e.preventDefault();
                setPublicTrustView(true);
                window.history.pushState(null, "", "/trust");
              }}
              className="shrink-0 font-medium text-[var(--accent-primary)] no-underline hover:underline"
            >
              {locale === "vi" ? "Trạng thái & Bảo mật" : "Trust & Status"}
            </a>
          </div>
        </aside>

        <div className="auth-action-panel">
          <div className="hidden lg:flex items-center justify-end gap-2 px-8 pt-6 opacity-85 hover:opacity-100 transition-opacity">
            <button
              type="button"
              data-testid="theme-switcher"
              aria-label={m.app.themeToggleLabel}
              onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
              className="wm-btn-secondary h-8 px-2.5 text-xs"
            >
              {theme === "light" ? (
                <>
                  <MoonIcon className="h-3.5 w-3.5 text-[var(--text-secondary)]" />
                  <span>{m.app.darkTheme}</span>
                </>
              ) : (
                <>
                  <SunIcon className="h-3.5 w-3.5 text-[var(--text-secondary)]" />
                  <span>{m.app.lightTheme}</span>
                </>
              )}
            </button>

            <button
              type="button"
              data-testid="locale-switcher"
              onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
              className="wm-btn-secondary h-8 px-2.5 text-xs font-medium"
            >
              <GlobeMarkIcon className="h-3.5 w-3.5 text-[var(--text-secondary)]" />
              {m.app.switchLang}
            </button>
          </div>

          <main className="flex flex-1 items-start justify-center px-4 pt-6 pb-8 sm:items-center sm:px-10 sm:py-10">
            <section
              data-testid="login-view"
              className="wm-enter auth-focal-card w-full max-w-[464px] p-6 sm:p-10"
            >
              <h1 className="m-0 text-[clamp(1.625rem,1.25rem+1.6vw,2.25rem)] font-semibold leading-[1.15] tracking-[-0.03em] text-[var(--text-primary)] [text-wrap:balance]">
                {m.app.loginTitle}
              </h1>
              <p className="mt-3 mb-0 text-[0.9375rem] leading-relaxed text-[var(--text-secondary)]">
                {m.app.loginSubtitle}
              </p>

              {loggedOutFromUrl && !authErrorFromUrl && (
                <div
                  role="status"
                  data-testid="login-logged-out-notice"
                  className="wm-alert-success mt-6 flex items-start gap-2.5 px-3.5 py-2.5 text-xs leading-relaxed"
                >
                  <CheckMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>{m.app.loginLoggedOutNotice}</span>
                </div>
              )}

              {authErrorFromUrl && (
                <div
                  role="alert"
                  data-testid="login-auth-error"
                  className="wm-alert-error mt-6 px-3.5 py-2.5 text-xs leading-relaxed"
                >
                  {authErrorCode === "expired" ? m.app.loginSessionExpiredError : m.app.loginAuthError}
                </div>
              )}

              <form onSubmit={(e) => void handleUnifiedLogin(e)} className="mt-8 space-y-5">
                <div>
                  <div className="mb-2 flex items-center justify-between gap-2">
                    <label
                      htmlFor="login-company-id"
                      className="block text-sm font-medium text-[var(--text-primary)]"
                    >
                      {locale === "vi" ? "Email công việc hoặc ID công ty" : "Work Email or Company ID"}
                    </label>
                    {hasCompanyId && (
                      <button
                        type="button"
                        data-testid="clear-company-id-btn"
                        onClick={handleClearCompanyId}
                        className="border-0 bg-transparent p-0 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--accent-primary)] cursor-pointer"
                      >
                        {m.app.loginCompanyIdClear}
                      </button>
                    )}
                  </div>
                  <input
                    id="login-company-id"
                    name="companyId"
                    type="text"
                    data-testid="login-company-id-input"
                    value={companyId}
                    onChange={(e) => {
                      setCompanyId(e.target.value);
                      setWasRemembered(false);
                      setDiscoveryNotice(null);
                    }}
                    autoComplete="username"
                    autoCorrect="off"
                    autoCapitalize="none"
                    spellCheck={false}
                    enterKeyHint="go"
                    placeholder={locale === "vi" ? "Email hoặc ID doanh nghiệp" : "Work email or Company ID"}
                    className="wm-input h-12 px-4 text-base font-mono"
                  />
                  {discoveryNotice && (
                    <p
                      role="status"
                      data-testid="email-discovery-notice"
                      className="mt-2 mb-0 text-xs leading-relaxed text-[var(--sem-amber-text)]"
                    >
                      {discoveryNotice}
                    </p>
                  )}
                  {wasRemembered && hasCompanyId && !discoveryNotice && (
                    <p className="mt-2 mb-0 text-xs leading-relaxed text-[var(--text-muted)]">
                      {m.app.loginCompanyIdRemembered}
                    </p>
                  )}
                </div>

                <button
                  type="submit"
                  disabled={discovering}
                  data-testid="login-platform-btn"
                  className="wm-btn-primary h-12 w-full text-base font-semibold"
                >
                  {hasCompanyId ? m.app.loginContinueWithCompany : m.app.loginPrimaryButton}
                </button>
              </form>

              <div className="mt-7 flex flex-wrap items-center justify-between gap-2 border-t border-[var(--border-subtle)] pt-5 text-xs leading-relaxed text-[var(--text-secondary)]">
                <p className="m-0">{m.app.loginAdminFallbackHint}</p>
                <a
                  href="/trust"
                  onClick={(e) => {
                    e.preventDefault();
                    setPublicTrustView(true);
                    window.history.pushState(null, "", "/trust");
                  }}
                  className="font-medium text-[var(--accent-primary)] no-underline hover:underline lg:hidden"
                >
                  {locale === "vi" ? "Trạng thái & Bảo mật →" : "Trust & Status →"}
                </a>
              </div>
            </section>
          </main>
        </div>
      </div>
    );
  }

  const allNavItems = navGroups.flatMap((g) => g.items);
  const mobileShortLabel = (key: NavKey, fallback: string): string => {
    if (locale === "vi") {
      switch (key) {
        case "dashboard":
          return "Tổng quan";
        case "tenants":
          return "Đơn vị";
        case "governance":
          return "Quyền";
        case "approvals":
          return "Duyệt";
        case "launcher":
          return "Ứng dụng";
        case "users":
          return "Nhân sự";
        case "apps":
          return "Kết nối";
        case "audit":
          return "Lịch sử";
        case "security":
          return "Bảo mật";
      }
    }
    switch (key) {
      case "dashboard":
        return "Overview";
      case "tenants":
        return "Units";
      case "governance":
        return "Access";
      case "approvals":
        return "Approvals";
      case "launcher":
        return "Apps";
      case "users":
        return "People";
      case "security":
        return "Security";
      default:
        return fallback;
    }
  };
  const mobilePrimaryKeys: NavKey[] = isEndUserPersona
    ? ["launcher", "security"]
    : isGlobalScope
      ? ["dashboard", "tenants", "governance", "approvals"]
      : ["launcher", "governance", "users", "approvals"];
  const mobilePrimaryTabs = mobilePrimaryKeys
    .map((k) => allNavItems.find((item) => item.key === k))
    .filter((item): item is { key: NavKey; label: string; icon: typeof OverviewIcon } => Boolean(item))
    .map((item) => ({ ...item, shortLabel: mobileShortLabel(item.key, item.label) }));
  const activeNavLabel =
    allNavItems.find((item) => item.key === activeNav)?.label ?? m.app.brandTitle;

  return (
    <div className="ws-shell">
      {/* Compact safe-area mobile top bar (< lg) */}
      <header className="ws-mobile-bar">
        <div className="flex min-w-0 items-center gap-2.5">
          <QtsBrandMark size={28} />
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold leading-tight text-[var(--text-primary)]">
              {activeNavLabel}
            </div>
            <div className="truncate text-[11px] text-[var(--text-secondary)]">
              {currentUser?.tenantDisplayName ?? (currentUser?.global ? m.app.globalScope : m.app.tenantScope)}
            </div>
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            aria-label={locale === "vi" ? "Hướng dẫn nhanh" : "Quick guide"}
            onClick={() => setHelpOpen(true)}
            className="ws-rail-btn h-10 w-10 p-0 text-xs font-semibold text-[var(--text-primary)]"
          >
            ?
          </button>
          <button
            type="button"
            aria-label={m.app.themeToggleLabel}
            onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
            className="ws-rail-btn h-10 w-10 p-0 text-[var(--text-primary)]"
          >
            {theme === "light" ? <MoonIcon className="h-4 w-4" /> : <SunIcon className="h-4 w-4" />}
          </button>
          <button
            type="button"
            aria-label={m.app.switchLang}
            onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
            className="ws-rail-btn h-10 px-2.5 text-xs font-semibold text-[var(--text-primary)]"
          >
            {m.app.switchLang}
          </button>
        </div>
      </header>

      {/* Desktop Navigation Rail (lg+) */}
      <aside className="ws-rail hidden lg:flex">
        <div className="flex min-h-0 flex-1 flex-col overflow-y-auto px-3 py-4">
          <div className="mb-4 hidden lg:flex items-center gap-2.5 px-2">
            <QtsBrandMark size={32} />
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold leading-tight tracking-tight text-[var(--text-primary)]">
                {m.app.brandTitle}
              </div>
              <div className="truncate text-xs text-[var(--text-secondary)]">
                {currentUser?.global ? m.app.globalScope : m.app.tenantScope}
              </div>
            </div>
          </div>

          <nav aria-label="Primary navigation" className="space-y-4">
            {navGroups.map((group) => (
              <div key={group.id} className="space-y-0.5">
                <div className="px-3 pb-1 text-xs font-medium text-[var(--text-muted)]">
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
                          className="ws-nav-link"
                        >
                          <Icon
                            className={`h-4 w-4 shrink-0 ${
                              isActive ? "text-[var(--accent-primary)]" : "text-[var(--text-muted)]"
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
        </div>

        {/* Account & utility controls anchored at rail bottom */}
        <div className="shrink-0 border-t border-[var(--border-subtle)] p-2.5 space-y-2">
          {currentUser && (
            <div
              data-testid="session-badge"
              className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-2.5 py-2 text-xs"
            >
              <div className="truncate font-semibold text-[var(--text-primary)]">
                {currentUser.email ?? currentUser.subject}
              </div>
              <div className="mt-1.5 flex flex-wrap gap-1">
                <span className="wm-pill wm-pill-blue text-[11px]">
                  {roleLabel(currentUser.persona ?? currentUser.role, locale)}
                </span>
                {currentUser.global ? (
                  <span className="wm-pill wm-pill-green text-[11px]">
                    {locale === "vi" ? "Admin: Toàn hệ thống" : "Admin: All apps"}
                  </span>
                ) : (
                  (currentUser.appAdminProducts ?? []).map((code) => (
                    <span key={code} className="wm-pill wm-pill-green text-[11px]">
                      Admin: {code}
                    </span>
                  ))
                )}
              </div>
            </div>
          )}

          <div className="grid grid-cols-2 gap-1.5">
            <button
              type="button"
              data-testid="theme-switcher"
              aria-label={m.app.themeToggleLabel}
              onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
              className="ws-rail-btn h-7 w-full text-[11px]"
            >
              {theme === "light" ? (
                <>
                  <MoonIcon className="h-3.5 w-3.5" />
                  <span>{m.app.darkTheme}</span>
                </>
              ) : (
                <>
                  <SunIcon className="h-3.5 w-3.5" />
                  <span>{m.app.lightTheme}</span>
                </>
              )}
            </button>

            <button
              type="button"
              data-testid="locale-switcher"
              onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
              className="ws-rail-btn h-7 w-full text-[11px]"
            >
              <GlobeMarkIcon className="h-3.5 w-3.5" />
              <span>{m.app.switchLang}</span>
            </button>

            <button
              type="button"
              data-testid="quick-help-btn"
              onClick={() => setHelpOpen(true)}
              className="ws-rail-btn h-7 w-full text-[11px]"
            >
              <span>? {locale === "vi" ? "Hướng dẫn" : "Guide"}</span>
            </button>

            <a
              href="/trust"
              onClick={(e) => {
                e.preventDefault();
                setPublicTrustView(true);
                window.history.pushState(null, "", "/trust");
              }}
              className="ws-rail-btn h-7 w-full text-[11px] no-underline"
            >
              <span>{locale === "vi" ? "Trạng thái" : "Status"}</span>
            </a>
          </div>

          <button
            type="button"
            data-testid="logout-btn"
            onClick={() => void handleLogout()}
            className="ws-rail-btn h-8 w-full text-xs text-[var(--text-primary)]"
          >
            <LogoutDoorIcon className="h-3.5 w-3.5 text-[var(--text-secondary)]" />
            <span>{m.app.logout}</span>
          </button>
        </div>
      </aside>

      {/* Main Content Plane */}
      <div className="flex min-w-0 flex-1 flex-col">
        {stepUpMaxAge !== null && (
          <div
            role="alert"
            data-testid="step-up-banner"
            className="border-b border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-6 py-3 text-[var(--sem-amber-text)] lg:px-10"
          >
            <div className="mx-auto flex max-w-[1160px] flex-wrap items-center justify-between gap-3">
              <div className="flex items-start gap-2.5">
                <AlertMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                <div>
                  <div className="text-sm font-semibold text-[var(--text-primary)]">
                    {m.app.stepUpTitle}
                  </div>
                  <p className="m-0 text-xs tabular-nums">
                    {m.app.stepUpDescription(stepUpMaxAge)}
                  </p>
                </div>
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  data-testid="step-up-reauth-btn"
                  onClick={handleStepUpReauth}
                  className="wm-btn-primary h-8 px-3.5 text-xs"
                >
                  {m.app.stepUpReauthButton}
                </button>
                <button
                  type="button"
                  onClick={() => setStepUpMaxAge(null)}
                  className="wm-btn-secondary h-8 px-3 text-xs"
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
            className="border-b border-[var(--sem-red-border)] bg-[var(--sem-red-bg)] px-6 py-2.5 text-xs text-[var(--sem-red-text)] lg:px-10"
          >
            <div className="mx-auto max-w-[1160px]">
              {sessionError === "SESSION_ERROR" ? m.app.sessionError : sessionError}
            </div>
          </div>
        )}

        <main className="ws-main-content mx-auto w-full max-w-[1160px] flex-1 px-4 py-4 sm:px-8 sm:py-7 lg:px-10 lg:py-9">
          <PageErrorBoundary resetKey={activeNav} locale={locale}>
            {activeNav === "launcher" && currentUser && (
              <WorkspaceLauncherPage locale={locale} currentUser={currentUser} onNavigate={selectNav} />
            )}
            {activeNav === "dashboard" && (
              <DashboardPage locale={locale} onNavigate={selectNav} />
            )}
            {activeNav === "tenants" && <TenantsPage locale={locale} />}
            {activeNav === "governance" && (
              <GovernancePage locale={locale} currentUser={currentUser} />
            )}
            {activeNav === "apps" && <AppsPage locale={locale} currentUser={currentUser} />}
            {activeNav === "users" && <UsersPage locale={locale} currentUser={currentUser} />}
            {activeNav === "approvals" && (
              <ApprovalsPage locale={locale} currentUser={currentUser} />
            )}
            {activeNav === "audit" && <AuditDlqPage locale={locale} />}
            {activeNav === "security" && <SecurityCenterPage locale={locale} />}
          </PageErrorBoundary>
        </main>
      </div>

      {/* Thumb-Zone Mobile Bottom Tab Bar (iOS HIG frosted glass + Material 3 active pill) */}
      <nav
        aria-label={locale === "vi" ? "Điều hướng nhanh di động" : "Mobile bottom navigation"}
        data-testid="mobile-bottom-nav"
        className="ws-mobile-tabbar"
      >
        {mobilePrimaryTabs.map(({ key, shortLabel, icon: Icon }) => {
          const isActive = activeNav === key;
          return (
            <a
              key={key}
              href={`#/${key}`}
              data-testid={`mobile-tab-${key}`}
              aria-current={isActive ? "page" : undefined}
              onClick={(e) => {
                e.preventDefault();
                selectNav(key);
              }}
              className="ws-mobile-tab"
            >
              <span className="ws-mobile-tab-pill" aria-hidden="true">
                <Icon className="h-5 w-5" />
              </span>
              <span className="ws-mobile-tab-label">{shortLabel}</span>
            </a>
          );
        })}
        <button
          type="button"
          data-testid="mobile-tab-more"
          aria-expanded={mobileNavOpen}
          aria-haspopup="dialog"
          onClick={(e) => {
            e.stopPropagation();
            setMobileNavOpen((prev) => !prev);
          }}
          className="ws-mobile-tab"
        >
          <span className="ws-mobile-tab-pill" aria-hidden="true">
            <MenuLinesIcon className="h-5 w-5" />
          </span>
          <span className="ws-mobile-tab-label">Menu</span>
        </button>
      </nav>

      {/* Native Top-Layer Bottom Sheet for Mobile Navigation & Account Controls */}
      <ModalDialog
        open={mobileNavOpen}
        title={m.app.brandTitle}
        subtitle={
          currentUser
            ? `${roleLabel(currentUser.persona ?? currentUser.role, locale)} · ${currentUser.email ?? currentUser.subject}`
            : undefined
        }
        size="md"
        closeLabel={m.common.close}
        testId="mobile-menu-sheet"
        onClose={() => setMobileNavOpen(false)}
      >
        <div className="space-y-5">
          <nav aria-label={locale === "vi" ? "Tất cả mục điều hướng" : "All navigation items"} className="space-y-4">
            {navGroups.map((group) => (
              <div key={group.id} className="space-y-1.5">
                <div className="px-2 text-xs font-medium text-[var(--text-muted)]">
                  {group.heading}
                </div>
                <ul className="m-0 list-none space-y-1 p-0">
                  {group.items.map(({ key, label, icon: Icon }) => {
                    const isActive = activeNav === key;
                    return (
                      <li key={key}>
                        <a
                          href={`#/${key}`}
                          aria-current={isActive ? "page" : undefined}
                          onClick={(e) => {
                            e.preventDefault();
                            selectNav(key);
                          }}
                          className="ws-nav-link min-h-[44px]"
                        >
                          <Icon
                            className={`h-4 w-4 shrink-0 ${
                              isActive ? "text-[var(--accent-primary)]" : "text-[var(--text-muted)]"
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

          <div className="border-t border-[var(--border-subtle)] pt-4 space-y-2.5">
            <div className="grid grid-cols-2 gap-2.5">
              <button
                type="button"
                onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
                className="wm-btn-secondary min-h-[44px] w-full text-xs"
              >
                {theme === "light" ? (
                  <>
                    <MoonIcon className="h-4 w-4" />
                    <span>{m.app.darkTheme}</span>
                  </>
                ) : (
                  <>
                    <SunIcon className="h-4 w-4" />
                    <span>{m.app.lightTheme}</span>
                  </>
                )}
              </button>
              <button
                type="button"
                onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
                className="wm-btn-secondary min-h-[44px] w-full text-xs"
              >
                <GlobeMarkIcon className="h-4 w-4" />
                <span>{m.app.switchLang}</span>
              </button>
            </div>
            <button
              type="button"
              onClick={() => void handleLogout()}
              className="wm-btn-danger min-h-[44px] w-full text-sm"
            >
              <LogoutDoorIcon className="h-4 w-4" />
              <span>{m.app.logout}</span>
            </button>
          </div>
        </div>
      </ModalDialog>

      {/* Contextual Plain-Language Quick Help Dialog */}
      <ModalDialog
        open={helpOpen}
        title={locale === "vi" ? `Hướng dẫn nhanh · ${activeNavLabel}` : `Quick Guide · ${activeNavLabel}`}
        subtitle={
          locale === "vi"
            ? "Giải thích ngắn gọn bằng ngôn ngữ dễ hiểu, không dùng thuật ngữ kỹ thuật."
            : "Plain-language guidance for this workspace section."
        }
        closeLabel={m.common.close}
        testId="contextual-help-modal"
        onClose={() => setHelpOpen(false)}
      >
        <div className="space-y-4 text-sm text-[var(--text-secondary)] leading-relaxed">
          {activeNav === "dashboard" && (
            <p className="m-0">
              {locale === "vi"
                ? "Trang Tổng quan hiển thị Điểm An toàn Hệ thống (0–100), các yêu cầu đang chờ duyệt và các bước thiết lập nhanh trong 3 phút. Bấm vào bất kỳ ô chỉ số nào để đi thẳng đến màn hình xử lý."
                : "Overview highlights your Platform Security Health Score (0–100), pending approvals, and the 3-minute setup checklist."}
            </p>
          )}
          {activeNav === "governance" && (
            <p className="m-0">
              {locale === "vi"
                ? "Quản lý gói phần mềm doanh nghiệp được mua, ủy quyền Admin cho từng phần mềm, thêm nhân sự trong Core HRM và bấm nút 'Thương hiệu & MFA' để gắn logo công ty cùng chính sách xác thực 2 lớp."
                : "Manage licensed software packages, delegate App Admins, onboard employees in Core HRM, and configure QTS Co-branding & MFA policies."}
            </p>
          )}
          {activeNav === "security" && (
            <p className="m-0">
              {locale === "vi"
                ? "Tại đây bạn xem toàn bộ thiết bị đang đăng nhập, đăng xuất từ xa các phiên lạ chỉ bằng 1 chạm, và kích hoạt Passkey (FaceID/Vân tay) hoặc mã OTP."
                : "Inspect active device sessions, sign out unfamiliar devices in one tap, and enroll Passkeys or OTP authenticators."}
            </p>
          )}
          {activeNav === "audit" && (
            <p className="m-0">
              {locale === "vi"
                ? "Theo dõi trạng thái đồng bộ dữ liệu sang các phần mềm con và tra cứu nhật ký hoạt động bảo mật. Bấm 'Xuất CSV' hoặc 'Xuất JSON' để tải báo cáo phục vụ kiểm toán."
                : "Monitor app sync deliveries and security audit trails. Use Export CSV or Export JSON to download compliance reports."}
            </p>
          )}
          {activeNav !== "dashboard" &&
            activeNav !== "governance" &&
            activeNav !== "security" &&
            activeNav !== "audit" && (
              <p className="m-0">
                {locale === "vi"
                  ? "Mọi thay đổi nhạy cảm trên QTS SSO đều được bảo vệ bằng cơ chế phê duyệt 2 bước, xác thực đa lớp (MFA) và ghi nhận đầy đủ vào nhật ký kiểm toán."
                  : "All sensitive changes in QTS SSO are protected by 4-eyes approval, multi-factor authentication, and immutable audit logging."}
              </p>
            )}
          <div className="flex flex-wrap justify-between gap-2 border-t border-[var(--border-subtle)] pt-3">
            <a
              href="/trust"
              onClick={(e) => {
                e.preventDefault();
                setHelpOpen(false);
                setPublicTrustView(true);
                window.history.pushState(null, "", "/trust");
              }}
              className="wm-btn-secondary h-9 px-3 text-xs no-underline"
            >
              {locale === "vi" ? "Xem Trang Tin cậy & Trạng thái" : "Open Trust & Status Center"}
            </a>
            <button
              type="button"
              onClick={() => setHelpOpen(false)}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {locale === "vi" ? "Đã hiểu" : "Got it"}
            </button>
          </div>
        </div>
      </ModalDialog>
      <PwaInstallBanner locale={locale} />
    </div>
  );
}
