import { Component, useCallback, useEffect, useMemo, useState, type ErrorInfo, type FormEvent, type ReactNode } from "react";
import { ApiError, apiClient } from "./api/client";
import type { AdminMeResponse, PublicTenantOption } from "./api/types";
import { executeDirectOidcPasswordLogin, isSafeRealmSlug } from "./domain/directLogin";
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
  RefreshArrowsIcon,
  ShieldMarkIcon,
  SunIcon
} from "./components/Icons";
import { ModalDialog } from "./components/ModalDialog";
import { PwaInstallBanner } from "./components/PwaInstallBanner";
import { QtsBrandMark } from "./components/QtsBrandMark";
import { roleLabel } from "./components/statusStyles";
import { QuickHelpDialog } from "./components/ui/QuickHelpDialog";
import {
  buildNavigationGroups,
  buildUnitDetailHash,
  parseHashRoute,
  type NavSection,
  type ParsedRoute,
  type UnitDetailTab
} from "./domain/navigation";
import { messages, type Locale } from "./i18n/messages";
import { AuditLogPage } from "./features/observability/AuditLogPage";
import { SyncPage } from "./features/observability/SyncPage";
import { PeoplePage } from "./features/people/PeoplePage";
import { UnitDetailPage } from "./features/units/UnitDetailPage";
import { UnitsListPage } from "./features/units/UnitsListPage";
import { ApprovalsPage } from "./pages/ApprovalsPage";
import { AppsPage } from "./pages/AppsPage";
import { DashboardPage } from "./pages/DashboardPage";
import { LegalDocumentPage, type LegalDocKind } from "./pages/LegalDocumentPage";
import { SecurityCenterPage } from "./pages/SecurityCenterPage";
import { TrustStatusPage } from "./pages/TrustStatusPage";
import { WorkspaceLauncherPage } from "./pages/WorkspaceLauncherPage";

export type NavKey = NavSection;

type PublicPageKind = "none" | "trust" | "legal-terms" | "legal-privacy";

function resolvePublicPage(): PublicPageKind {
  if (typeof window === "undefined") {
    return "none";
  }
  const p = window.location.pathname.replace(/\/+$/, "").toLowerCase();
  const h = window.location.hash.replace(/\/+$/, "").toLowerCase();
  if (p === "/trust" || p === "/status" || h === "#/trust" || h === "#/status") {
    return "trust";
  }
  if (p === "/legal/terms" || p === "/terms" || h === "#/legal/terms" || h === "#/terms") {
    return "legal-terms";
  }
  if (p === "/legal/privacy" || p === "/privacy" || h === "#/legal/privacy" || h === "#/privacy") {
    return "legal-privacy";
  }
  return "none";
}

type SessionStatus = "loading" | "authenticated" | "unauthenticated" | "error";
type ThemeMode = "light" | "dark";

export const REMEMBERED_COMPANY_ID_KEY = "qts_sso_company_id";

function readRememberedCompanyId(): string {
  if (typeof window === "undefined") return "";
  try {
    return (window.localStorage.getItem(REMEMBERED_COMPANY_ID_KEY) ?? "").trim();
  } catch {
    return "";
  }
}

function saveRememberedCompanyId(value: string): void {
  if (typeof window === "undefined") return;
  const normalized = value.trim();
  try {
    if (normalized && normalized.toLowerCase() !== "platform") {
      window.localStorage.setItem(REMEMBERED_COMPANY_ID_KEY, normalized);
    } else {
      window.localStorage.removeItem(REMEMBERED_COMPANY_ID_KEY);
    }
  } catch {
    // Ignore storage restrictions
  }
}

export function extractRealmSlugFromIssuer(issuer?: string | null): string {
  if (!issuer) return "platform";
  const match = issuer.match(/\/realms\/([^/]+)\/?$/);
  return match && match[1] ? match[1] : "platform";
}

function iconForNavKey(key: string) {
  switch (key) {
    case "dashboard":
      return OverviewIcon;
    case "approvals":
      return ApprovalCheckIcon;
    case "tenants":
    case "my-unit":
      return BuildingIcon;
    case "users":
      return DirectoryUsersIcon;
    case "apps":
    case "launcher":
      return AppGridIcon;
    case "sync":
      return RefreshArrowsIcon;
    case "audit":
      return LedgerScrollIcon;
    case "security":
    default:
      return ShieldMarkIcon;
  }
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
    // Keep navigation chrome usable
  }

  render() {
    if (this.state.hasError) {
      return (
        <div role="alert" className="wm-card p-6 space-y-3">
          <div className="text-base font-semibold text-[var(--text-primary)]">
            {this.props.locale === "vi" ? "Không thể hiển thị mục này" : "Unable to display this section"}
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
  const [route, setRoute] = useState<ParsedRoute>(() =>
    parseHashRoute(typeof window !== "undefined" ? window.location.hash : "", null)
  );
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [currentUser, setCurrentUser] = useState<AdminMeResponse | null>(null);
  const [sessionStatus, setSessionStatus] = useState<SessionStatus>("loading");
  const [sessionError, setSessionError] = useState<string | null>(null);
  const [stepUpMaxAge, setStepUpMaxAge] = useState<number | null>(null);
  const [stepUpRequiredAcr, setStepUpRequiredAcr] = useState<string>("urn:qts:loa:2");

  const [companyId, setCompanyId] = useState<string>(() => readRememberedCompanyId());
  const [loginEmail, setLoginEmail] = useState<string>("");
  const [loginPassword, setLoginPassword] = useState<string>("");
  const [showLoginPassword, setShowLoginPassword] = useState<boolean>(false);
  const [publicTenants, setPublicTenants] = useState<PublicTenantOption[]>([]);
  const [rememberedSlug, setRememberedSlug] = useState<string>(() => readRememberedCompanyId());
  const [verifiedUnitName, setVerifiedUnitName] = useState<string | null>(null);
  const [discoveryNotice, setDiscoveryNotice] = useState<string | null>(null);
  const [discovering, setDiscovering] = useState(false);

  const [publicPage, setPublicPage] = useState<PublicPageKind>(() => resolvePublicPage());
  const [helpOpen, setHelpOpen] = useState(false);

  const [authErrorCode] = useState<string | null>(() => {
    if (typeof window === "undefined") return null;
    const raw = new URLSearchParams(window.location.search).get("auth_error");
    return raw && raw.trim() !== "" ? raw.trim() : null;
  });
  const authErrorFromUrl = authErrorCode !== null;

  const [loggedOutFromUrl] = useState(() => {
    if (typeof window === "undefined") return false;
    return new URLSearchParams(window.location.search).get("logged_out") === "1";
  });

  const m = messages[locale];
  const isVi = locale === "vi";

  // Theme switch with 1-frame transition guard so color & background NEVER flash white-on-white
  const toggleTheme = useCallback(() => {
    if (typeof document !== "undefined") {
      document.documentElement.classList.add("theme-switching");
    }
    setTheme((prev) => (prev === "light" ? "dark" : "light"));
    if (typeof window !== "undefined" && typeof document !== "undefined") {
      window.requestAnimationFrame(() => {
        window.requestAnimationFrame(() => {
          document.documentElement.classList.remove("theme-switching");
        });
      });
    }
  }, []);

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
    if (typeof window === "undefined") return;
    const onHashChange = () => {
      setPublicPage(resolvePublicPage());
      setRoute(parseHashRoute(window.location.hash, currentUser));
    };
    window.addEventListener("hashchange", onHashChange);
    window.addEventListener("popstate", onHashChange);
    return () => {
      window.removeEventListener("hashchange", onHashChange);
      window.removeEventListener("popstate", onHashChange);
    };
  }, [currentUser]);

  const openPublicPage = useCallback((target: PublicPageKind) => {
    setPublicPage(target);
    if (typeof window !== "undefined") {
      const pathMap: Record<PublicPageKind, string> = {
        none: "/",
        trust: "/trust",
        "legal-terms": "/legal/terms",
        "legal-privacy": "/legal/privacy"
      };
      window.history.pushState(null, "", pathMap[target]);
      try {
        if (typeof window.scrollTo === "function") {
          window.scrollTo(0, 0);
        }
      } catch {
        // jsdom does not implement scrollTo
      }
    }
  }, []);

  const openLegalDoc = useCallback(
    (doc: LegalDocKind) => {
      openPublicPage(doc === "terms" ? "legal-terms" : "legal-privacy");
    },
    [openPublicPage]
  );

  const navigateHash = useCallback(
    (targetHash: string) => {
      setMobileNavOpen(false);
      if (typeof window !== "undefined" && window.location.hash !== targetHash) {
        window.history.pushState(null, "", targetHash);
      }
      setRoute(parseHashRoute(targetHash, currentUser));
    },
    [currentUser]
  );

  const selectNav = useCallback(
    (key: string) => {
      if (key === "my-unit" && currentUser?.tenantId) {
        navigateHash(buildUnitDetailHash(currentUser.tenantId, "overview"));
        return;
      }
      navigateHash(`#/${key}`);
    },
    [currentUser?.tenantId, navigateHash]
  );

  const openUnitDetail = useCallback(
    (tenantId: string, tab: UnitDetailTab = "overview") => {
      navigateHash(buildUnitDetailHash(tenantId, tab));
    },
    [navigateHash]
  );

  useEffect(() => {
    const unsubscribe = apiClient.onStepUpRequired((maxAge, requiredAcr) => {
      setStepUpMaxAge(maxAge);
      setStepUpRequiredAcr(requiredAcr ?? "urn:qts:loa:2");
    });
    return unsubscribe;
  }, []);

  // Load active public tenants once while unauthenticated for unit suggestions & verified CTA naming
  useEffect(() => {
    if (sessionStatus !== "unauthenticated") return;
    let cancelled = false;
    const loader =
      typeof apiClient.listPublicTenants === "function"
        ? apiClient.listPublicTenants()
        : Promise.resolve([]);
    loader
      .then((list) => {
        if (cancelled) return;
        setPublicTenants(Array.isArray(list) ? list : []);
      })
      .catch(() => {
        if (!cancelled) setPublicTenants([]);
      });
    return () => {
      cancelled = true;
    };
  }, [sessionStatus]);

  useEffect(() => {
    if (sessionStatus !== "unauthenticated") return;
    const trimmed = companyId.trim().toLowerCase();
    if (!trimmed || trimmed.includes("@") || trimmed === "platform" || trimmed === "superadmin") {
      setVerifiedUnitName(null);
      return;
    }
    const hit = publicTenants.find((t) => t.unitCode.toLowerCase() === trimmed);
    setVerifiedUnitName(hit ? hit.displayName : null);
  }, [sessionStatus, companyId, publicTenants]);

  useEffect(() => {
    let active = true;
    apiClient
      .getMe()
      .then((me) => {
        if (!active) return;
        setCurrentUser(me);
        setSessionStatus("authenticated");
        setSessionError(null);
        const authenticatedRealm = extractRealmSlugFromIssuer(me.issuer);
        if (authenticatedRealm && authenticatedRealm !== "platform") {
          saveRememberedCompanyId(authenticatedRealm);
          setCompanyId(authenticatedRealm);
          setRememberedSlug(authenticatedRealm);
        }
        let postAuthNav: string | null = null;
        try {
          const storedNav = window.sessionStorage.getItem("qts_post_auth_nav");
          if (storedNav) postAuthNav = storedNav;
          window.sessionStorage.removeItem("qts_post_auth_nav");
        } catch {
          // ignore
        }
        const initialHash = postAuthNav ? `#/${postAuthNav}` : window.location.hash;
        const parsed = parseHashRoute(initialHash, me);
        setRoute(parsed);
        if (postAuthNav && typeof window !== "undefined") {
          window.history.replaceState(null, "", `#/${parsed.section}`);
        }
      })
      .catch((err) => {
        if (!active) return;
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

  async function resolveLoginRealmSlug(rawUnit: string, rawEmail: string): Promise<string | null> {
    const unit = rawUnit.trim();
    const email = rawEmail.trim();

    // Convenience: if user typed an email directly into the Unit field (or left Unit blank and typed email in Row 2)
    const emailForDiscovery = unit.includes("@") ? unit : !unit && email.includes("@") ? email : null;
    if (emailForDiscovery) {
      setDiscovering(true);
      try {
        const res = await apiClient.discoverByEmail(emailForDiscovery);
        if (res.matched && res.tenantSlug) {
          saveRememberedCompanyId(res.tenantSlug);
          setCompanyId(res.tenantSlug);
          setRememberedSlug(res.tenantSlug);
          return res.tenantSlug;
        }
        setDiscoveryNotice(
          isVi
            ? "Email này chưa gắn tự động với đơn vị. Vui lòng nhập mã đơn vị ở hàng Đơn vị để tiếp tục."
            : "This email is not linked to an enterprise domain. Enter your Unit ID above to continue."
        );
        return null;
      } catch {
        setDiscoveryNotice(
          isVi
            ? "Không thể nhận diện tự động tên miền. Vui lòng nhập mã đơn vị."
            : "Could not resolve email domain automatically. Enter your Unit ID."
        );
        return null;
      } finally {
        setDiscovering(false);
      }
    }

    if (unit) {
      const loweredUnit = unit.toLowerCase();
      if (loweredUnit === "superadmin" || loweredUnit === "platform") {
        return "platform";
      }
      if (!isSafeRealmSlug(unit)) {
        setDiscoveryNotice(
          isVi
            ? "Mã đơn vị chỉ gồm chữ cái không dấu, số và dấu gạch ngang (ví dụ: qts)."
            : "Unit ID must contain only letters, digits, and hyphens (e.g. qts)."
        );
        return null;
      }
      saveRememberedCompanyId(unit);
      setRememberedSlug(unit);
      return unit;
    }

    const loweredEmail = email.toLowerCase();
    if (loweredEmail === "superadmin" || loweredEmail === "platform") {
      return "platform";
    }

    setDiscoveryNotice(
      isVi
        ? "Vui lòng nhập mã đơn vị (ví dụ: qts) hoặc email công việc của bạn."
        : "Enter your Unit ID (e.g. qts) or work email to continue."
    );
    return null;
  }

  async function handleUnifiedLogin(e: FormEvent) {
    e.preventDefault();
    setDiscoveryNotice(null);
    const promptSuffix = loggedOutFromUrl ? "?prompt=login" : "";
    const rawUnit = companyId.trim();
    const rawEmail = loginEmail.trim();
    const effectiveUsername = rawEmail || (rawUnit.includes("@") ? rawUnit : "");
    const hasPassword = loginPassword.length > 0;

    if (hasPassword && !effectiveUsername) {
      setDiscoveryNotice(
        isVi
          ? "Vui lòng nhập email hoặc tên đăng nhập trước khi bấm Đăng nhập."
          : "Enter your email or username before signing in."
      );
      return;
    }

    const realmSlug = await resolveLoginRealmSlug(rawUnit, rawEmail);
    if (!realmSlug) {
      return;
    }

    if (hasPassword && effectiveUsername) {
      setDiscovering(true);
      const result = await executeDirectOidcPasswordLogin({
        realmSlug,
        username: effectiveUsername,
        password: loginPassword,
        promptSuffix
      });

      if (result.status === "submitted") {
        return;
      }
      if (result.status === "already_authenticated") {
        navigateTo("/");
        return;
      }
      if (result.status === "invalid_unit") {
        setDiscovering(false);
        setDiscoveryNotice(
          isVi
            ? `Không tìm thấy đơn vị "${realmSlug}" hoặc đơn vị chưa được kích hoạt.`
            : `Unit "${realmSlug}" was not found or is not active.`
        );
        return;
      }
      setDiscovering(false);
      navigateTo(result.redirectUrl ?? `/oauth2/authorization/${encodeURIComponent(realmSlug)}${promptSuffix}`);
      return;
    }

    navigateTo(`/oauth2/authorization/${encodeURIComponent(realmSlug)}${promptSuffix}`);
  }

  async function handlePasskeyShortcut() {
    setDiscoveryNotice(null);
    const promptSuffix = loggedOutFromUrl ? "?prompt=login" : "";
    const realmSlug = await resolveLoginRealmSlug(companyId, loginEmail);
    if (!realmSlug) {
      return;
    }
    navigateTo(`/oauth2/authorization/${encodeURIComponent(realmSlug)}${promptSuffix}`);
  }

  async function handleForgotPasswordShortcut() {
    setDiscoveryNotice(null);
    const realmSlug = await resolveLoginRealmSlug(companyId, loginEmail);
    if (!realmSlug) {
      return;
    }
    navigateTo(`/realms/${encodeURIComponent(realmSlug)}/login-actions/reset-credentials?client_id=admin-portal`);
  }

  function handleClearInputOnly() {
    setCompanyId("");
    setVerifiedUnitName(null);
    setDiscoveryNotice(null);
  }

  function handleForgetRememberedUnit() {
    setCompanyId("");
    setRememberedSlug("");
    setVerifiedUnitName(null);
    setDiscoveryNotice(null);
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
      // Clear local session state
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

  const navGroups = useMemo(() => buildNavigationGroups(currentUser, locale), [currentUser, locale]);
  const allNavItems = useMemo(() => navGroups.flatMap((g) => g.items), [navGroups]);

  if (publicPage === "trust") {
    return (
      <TrustStatusPage
        locale={locale}
        theme={theme}
        onToggleTheme={toggleTheme}
        onToggleLocale={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
        onOpenLegal={openLegalDoc}
        onBackToPortal={() => openPublicPage("none")}
      />
    );
  }

  if (publicPage === "legal-terms" || publicPage === "legal-privacy") {
    return (
      <LegalDocumentPage
        doc={publicPage === "legal-terms" ? "terms" : "privacy"}
        locale={locale}
        theme={theme}
        onToggleTheme={toggleTheme}
        onToggleLocale={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
        onSelectDoc={openLegalDoc}
        onOpenTrust={() => openPublicPage("trust")}
        onBackToPortal={() => openPublicPage("none")}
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
            </div>
          </div>
        </aside>
        <main className="mx-auto w-full max-w-[1400px] flex-1 space-y-6 px-5 py-8 sm:px-8 lg:px-10">
          <p className="m-0 text-sm text-[var(--text-secondary)]" role="status">
            {m.app.loadingSession}
          </p>
          <div className="wm-skeleton h-16 w-full" />
          <div className="wm-skeleton h-28 w-full" />
        </main>
      </div>
    );
  }

  if (sessionStatus === "unauthenticated") {
    const hasInput = companyId.trim() !== "";
    const isRememberedActive = rememberedSlug !== "" && companyId.trim().toLowerCase() === rememberedSlug.toLowerCase();
    const promptSuffix = loggedOutFromUrl ? "?prompt=login" : "";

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
            <div className="flex shrink-0 items-center gap-1.5 lg:hidden">
              <button
                type="button"
                aria-label={m.app.themeToggleLabel}
                onClick={toggleTheme}
                className="ws-rail-btn h-10 w-10 p-0"
              >
                {theme === "light" ? <MoonIcon className="h-4 w-4" /> : <SunIcon className="h-4 w-4" />}
              </button>
              <button
                type="button"
                aria-label={m.app.switchLang}
                onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
                className="ws-rail-btn h-10 px-2.5 text-xs font-semibold"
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

          <div className="auth-brand-content hidden lg:flex flex-col gap-2 text-xs text-[var(--text-secondary)]">
            <div className="flex items-center justify-between gap-3">
              <span>{m.app.loginFooterHint}</span>
              <a
                href="/trust"
                data-testid="login-trust-link"
                onClick={(e) => {
                  e.preventDefault();
                  openPublicPage("trust");
                }}
                className="shrink-0 font-medium text-[var(--accent-primary)] no-underline hover:underline"
              >
                {isVi ? "Trạng thái hệ thống" : "System status"}
              </a>
            </div>
            <div className="flex flex-wrap items-center gap-2.5 text-[11px] text-[var(--text-muted)]">
              <a
                href="/legal/terms"
                data-testid="login-legal-terms-link"
                onClick={(e) => {
                  e.preventDefault();
                  openLegalDoc("terms");
                }}
                className="text-[var(--text-secondary)] no-underline hover:text-[var(--accent-primary)] hover:underline"
              >
                {isVi ? "Điều khoản sử dụng" : "Terms of Service"}
              </a>
              <span aria-hidden="true">·</span>
              <a
                href="/legal/privacy"
                data-testid="login-legal-privacy-link"
                onClick={(e) => {
                  e.preventDefault();
                  openLegalDoc("privacy");
                }}
                className="text-[var(--text-secondary)] no-underline hover:text-[var(--accent-primary)] hover:underline"
              >
                {isVi ? "Bảo vệ dữ liệu cá nhân (NĐ 13)" : "Privacy Policy (Decree 13)"}
              </a>
            </div>
          </div>
        </aside>

        <div className="auth-action-panel">
          <div className="hidden lg:flex items-center justify-end gap-2 px-8 pt-6">
            <button
              type="button"
              data-testid="theme-switcher"
              aria-label={m.app.themeToggleLabel}
              onClick={toggleTheme}
              className="wm-btn-secondary h-8 px-2.5 text-xs"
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
              className="wm-btn-secondary h-8 px-2.5 text-xs font-medium"
            >
              <GlobeMarkIcon className="h-3.5 w-3.5" />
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
              <p className="mt-2.5 mb-0 text-[0.9375rem] leading-relaxed text-[var(--text-secondary)]">
                {isVi
                  ? "Nhập đơn vị, email công việc và mật khẩu để đăng nhập trực tiếp vào hệ thống."
                  : "Enter your unit, work email, and password to sign in directly."}
              </p>

              {loggedOutFromUrl && !authErrorFromUrl && (
                <div
                  role="status"
                  data-testid="login-logged-out-notice"
                  className="wm-alert-success mt-5 flex items-start gap-2.5 px-3.5 py-2.5 text-xs leading-relaxed"
                >
                  <CheckMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>{m.app.loginLoggedOutNotice}</span>
                </div>
              )}

              {authErrorFromUrl && (
                <div
                  role="alert"
                  data-testid="login-auth-error"
                  className="wm-alert-error mt-5 px-3.5 py-2.5 text-xs leading-relaxed"
                >
                  {authErrorCode === "expired" ? m.app.loginSessionExpiredError : m.app.loginAuthError}
                </div>
              )}

              <form onSubmit={(e) => void handleUnifiedLogin(e)} className="mt-6 space-y-4">
                {/* Hàng 1: Đơn vị */}
                <div>
                  <div className="mb-1.5 flex items-center justify-between gap-2">
                    <label
                      htmlFor="login-company-id"
                      className="block text-sm font-medium text-[var(--text-primary)]"
                    >
                      {isVi ? "Đơn vị" : "Unit"}
                    </label>
                    {hasInput && (
                      <button
                        type="button"
                        data-testid="clear-company-id-btn"
                        onClick={handleClearInputOnly}
                        className="shrink-0 whitespace-nowrap border-0 bg-transparent p-0 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--accent-primary)] cursor-pointer"
                      >
                        {isVi ? "Xóa nội dung" : "Clear input"}
                      </button>
                    )}
                  </div>
                  <input
                    id="login-company-id"
                    name="companyId"
                    type="text"
                    list="sso-unit-options"
                    data-testid="login-company-id-input"
                    value={companyId}
                    onChange={(e) => {
                      setCompanyId(e.target.value);
                      setDiscoveryNotice(null);
                    }}
                    autoComplete="organization"
                    autoCorrect="off"
                    autoCapitalize="none"
                    spellCheck={false}
                    enterKeyHint="next"
                    placeholder={isVi ? "Mã đơn vị (vd: qts) hoặc để trống theo email" : "Unit ID (e.g. qts) or leave blank for email"}
                    className="wm-input h-11 px-3.5 text-sm font-mono"
                  />
                  {publicTenants.length > 0 && (
                    <datalist id="sso-unit-options">
                      {publicTenants.map((unit) => (
                        <option key={unit.id} value={unit.unitCode}>
                          {unit.displayName}
                        </option>
                      ))}
                    </datalist>
                  )}
                  {rememberedSlug && !discoveryNotice && (
                    <div className="mt-1.5 flex flex-wrap items-center justify-between gap-2 text-xs leading-relaxed text-[var(--text-muted)]">
                      <span>
                        {isRememberedActive
                          ? isVi
                            ? `Đang dùng đơn vị đã nhớ (${verifiedUnitName ?? rememberedSlug}).`
                            : `Using remembered unit (${verifiedUnitName ?? rememberedSlug}).`
                          : isVi
                            ? `Đơn vị đã nhớ: ${verifiedUnitName ?? rememberedSlug}`
                            : `Remembered unit: ${verifiedUnitName ?? rememberedSlug}`}
                      </span>
                      <button
                        type="button"
                        data-testid="forget-company-id-btn"
                        onClick={handleForgetRememberedUnit}
                        className="shrink-0 whitespace-nowrap border-0 bg-transparent p-0 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--sem-red-text)] cursor-pointer"
                      >
                        {isVi ? "Quên đơn vị này" : "Forget unit"}
                      </button>
                    </div>
                  )}
                </div>

                {/* Hàng 2: Email / Tên đăng nhập */}
                <div>
                  <label
                    htmlFor="login-email"
                    className="mb-1.5 block text-sm font-medium text-[var(--text-primary)]"
                  >
                    {isVi ? "Email hoặc tên đăng nhập" : "Email or username"}
                  </label>
                  <input
                    id="login-email"
                    name="username"
                    type="text"
                    data-testid="login-email-input"
                    value={loginEmail}
                    onChange={(e) => {
                      setLoginEmail(e.target.value);
                      setDiscoveryNotice(null);
                    }}
                    autoComplete="username"
                    autoCorrect="off"
                    autoCapitalize="none"
                    spellCheck={false}
                    enterKeyHint="next"
                    placeholder={isVi ? "ten@congty.vn hoặc superadmin" : "name@company.vn or superadmin"}
                    className="wm-input h-11 px-3.5 text-sm"
                  />
                </div>

                {/* Hàng 3: Mật khẩu */}
                <div>
                  <div className="mb-1.5 flex items-center justify-between gap-2">
                    <label
                      htmlFor="login-password"
                      className="block text-sm font-medium text-[var(--text-primary)]"
                    >
                      {isVi ? "Mật khẩu" : "Password"}
                    </label>
                    <button
                      type="button"
                      data-testid="login-forgot-password-btn"
                      onClick={() => void handleForgotPasswordShortcut()}
                      className="shrink-0 whitespace-nowrap border-0 bg-transparent p-0 text-xs font-medium text-[var(--accent-primary)] hover:underline cursor-pointer"
                    >
                      {isVi ? "Quên mật khẩu?" : "Forgot password?"}
                    </button>
                  </div>
                  <div className="relative">
                    <input
                      id="login-password"
                      name="password"
                      type={showLoginPassword ? "text" : "password"}
                      data-testid="login-password-input"
                      value={loginPassword}
                      onChange={(e) => {
                        setLoginPassword(e.target.value);
                        setDiscoveryNotice(null);
                      }}
                      autoComplete="current-password"
                      enterKeyHint="go"
                      placeholder={isVi ? "Nhập mật khẩu" : "Enter password"}
                      className="wm-input h-11 pl-3.5 pr-11 text-sm"
                    />
                    <button
                      type="button"
                      data-testid="toggle-password-visibility-btn"
                      onClick={() => setShowLoginPassword((prev) => !prev)}
                      aria-label={
                        showLoginPassword
                          ? isVi
                            ? "Ẩn mật khẩu"
                            : "Hide password"
                          : isVi
                            ? "Hiện mật khẩu"
                            : "Show password"
                      }
                      aria-pressed={showLoginPassword}
                      className="absolute inset-y-0 right-0 flex items-center border-0 bg-transparent px-3 text-[var(--text-secondary)] hover:text-[var(--text-primary)] cursor-pointer"
                    >
                      {showLoginPassword ? (
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                          <path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7Z" />
                          <circle cx="12" cy="12" r="3" />
                        </svg>
                      ) : (
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                          <path d="M9.88 9.88a3 3 0 1 0 4.24 4.24" />
                          <path d="M10.73 5.08A10.43 10.43 0 0 1 12 5c6.5 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68" />
                          <path d="M6.61 6.61A13.526 13.526 0 0 0 2 12s3.5 7 10 7a9.74 9.74 0 0 0 5.39-1.61" />
                          <line x1="2" x2="22" y1="2" y2="22" />
                        </svg>
                      )}
                    </button>
                  </div>
                </div>

                {discoveryNotice && (
                  <p
                    role="status"
                    data-testid="email-discovery-notice"
                    className="m-0 rounded-lg border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-3 py-2 text-xs leading-relaxed text-[var(--sem-amber-text)]"
                  >
                    {discoveryNotice}
                  </p>
                )}

                <div className="space-y-2.5 pt-1">
                  <button
                    type="submit"
                    disabled={discovering}
                    data-testid="login-platform-btn"
                    className="wm-btn-primary h-11 w-full text-[0.9375rem] font-semibold"
                  >
                    {discovering
                      ? isVi
                        ? "Đang đăng nhập..."
                        : "Signing in..."
                      : loginPassword.length > 0
                        ? verifiedUnitName
                          ? isVi
                            ? `Đăng nhập vào ${verifiedUnitName}`
                            : `Sign in to ${verifiedUnitName}`
                          : isVi
                            ? "Đăng nhập"
                            : "Sign in"
                        : verifiedUnitName
                          ? isVi
                            ? `Tiếp tục đến ${verifiedUnitName}`
                            : `Continue to ${verifiedUnitName}`
                          : isVi
                            ? "Tiếp tục"
                            : "Continue"}
                  </button>

                  <button
                    type="button"
                    disabled={discovering}
                    data-testid="login-passkey-btn"
                    onClick={() => void handlePasskeyShortcut()}
                    className="wm-btn-secondary h-10 w-full text-xs font-medium"
                  >
                    {isVi
                      ? "Đăng nhập bằng Passkey (Windows Hello / Touch ID)"
                      : "Sign in with Passkey (Windows Hello / Touch ID)"}
                  </button>
                </div>
              </form>

              <div className="mt-7 flex flex-wrap items-center justify-between gap-2 border-t border-[var(--border-subtle)] pt-5 text-xs">
                <a
                  href={`/oauth2/authorization/platform${promptSuffix}`}
                  data-testid="platform-admin-login-link"
                  className="font-medium text-[var(--accent-primary)] no-underline hover:underline"
                >
                  {isVi ? "Đăng nhập quản trị trung tâm →" : "Platform Admin Sign-In →"}
                </a>
                <a
                  href="/trust"
                  onClick={(e) => {
                    e.preventDefault();
                    openPublicPage("trust");
                  }}
                  className="font-medium text-[var(--text-secondary)] no-underline hover:underline lg:hidden"
                >
                  {isVi ? "Trạng thái hệ thống" : "System status"}
                </a>
              </div>
              <div className="mt-3 flex flex-wrap items-center justify-center gap-2.5 text-[11px] text-[var(--text-muted)] lg:hidden">
                <a
                  href="/legal/terms"
                  onClick={(e) => {
                    e.preventDefault();
                    openLegalDoc("terms");
                  }}
                  className="text-[var(--text-secondary)] no-underline hover:text-[var(--accent-primary)] hover:underline"
                >
                  {isVi ? "Điều khoản sử dụng" : "Terms of Service"}
                </a>
                <span aria-hidden="true">·</span>
                <a
                  href="/legal/privacy"
                  onClick={(e) => {
                    e.preventDefault();
                    openLegalDoc("privacy");
                  }}
                  className="text-[var(--text-secondary)] no-underline hover:text-[var(--accent-primary)] hover:underline"
                >
                  {isVi ? "Bảo vệ dữ liệu cá nhân (NĐ 13)" : "Privacy Policy (Decree 13)"}
                </a>
              </div>
            </section>
          </main>
        </div>
      </div>
    );
  }

  const activeNavKey =
    route.section === "unit-detail"
      ? currentUser?.global
        ? "tenants"
        : "my-unit"
      : route.section;
  const activeNavLabel =
    allNavItems.find((item) => item.key === activeNavKey)?.label ?? m.app.brandTitle;

  const mobilePrimaryTabs = allNavItems.filter((item) => item.priorityMobile).slice(0, 4);

  const isWideWorkspace =
    route.section === "users" ||
    route.section === "tenants" ||
    route.section === "apps" ||
    route.section === "sync" ||
    route.section === "audit";

  return (
    <div className="ws-shell">
      <header className="ws-mobile-bar">
        <div className="flex min-w-0 items-center gap-2.5">
          <QtsBrandMark size={28} />
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold leading-tight text-[var(--text-primary)]">
              {activeNavLabel}
            </div>
            <div className="truncate text-[11px] text-[var(--text-secondary)]">
              {currentUser?.tenantDisplayName ??
                (currentUser?.global ? m.app.globalScope : m.app.tenantScope)}
            </div>
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            aria-label={isVi ? "Trợ giúp" : "Help"}
            onClick={() => setHelpOpen(true)}
            className="ws-rail-btn h-10 w-10 p-0 text-xs font-semibold"
          >
            ?
          </button>
          <button
            type="button"
            aria-label={m.app.themeToggleLabel}
            onClick={toggleTheme}
            className="ws-rail-btn h-10 w-10 p-0"
          >
            {theme === "light" ? <MoonIcon className="h-4 w-4" /> : <SunIcon className="h-4 w-4" />}
          </button>
          <button
            type="button"
            aria-label={m.app.switchLang}
            onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
            className="ws-rail-btn h-10 px-2.5 text-xs font-semibold"
          >
            {m.app.switchLang}
          </button>
        </div>
      </header>

      <aside className="ws-rail hidden lg:flex">
        <div className="flex min-h-0 flex-1 flex-col overflow-y-auto px-3 py-4">
          <div className="mb-4 flex items-center gap-2.5 px-2">
            <QtsBrandMark size={32} />
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold leading-tight tracking-tight text-[var(--text-primary)]">
                {m.app.brandTitle}
              </div>
              <div className="truncate text-xs text-[var(--text-secondary)]">
                {currentUser?.global
                  ? m.app.globalScope
                  : currentUser?.tenantDisplayName ?? m.app.tenantScope}
              </div>
            </div>
          </div>

          <nav aria-label="Primary navigation" className="space-y-4">
            {navGroups.map((group) => (
              <div key={group.id} className="space-y-0.5">
                <div className="px-3 pb-1 text-[11px] font-semibold uppercase tracking-wider text-[var(--text-muted)]">
                  {group.heading}
                </div>
                <ul className="m-0 list-none space-y-0.5 p-0">
                  {group.items.map((item) => {
                    const Icon = iconForNavKey(item.key);
                    const isActive = activeNavKey === item.key;
                    return (
                      <li key={item.key}>
                        <a
                          href={item.hash}
                          data-testid={`nav-${item.key}`}
                          aria-current={isActive ? "page" : undefined}
                          onClick={(e) => {
                            e.preventDefault();
                            navigateHash(item.hash);
                          }}
                          className="ws-nav-link"
                        >
                          <Icon
                            className={`h-4 w-4 shrink-0 ${
                              isActive ? "text-[var(--accent-primary)]" : "text-[var(--text-muted)]"
                            }`}
                          />
                          <span className="truncate">{item.label}</span>
                        </a>
                      </li>
                    );
                  })}
                </ul>
              </div>
            ))}
          </nav>
        </div>

        <div className="shrink-0 border-t border-[var(--border-subtle)] p-2.5 space-y-2">
          {currentUser && (
            <div
              data-testid="session-badge"
              className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-2.5 py-2 text-xs"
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
                    {isVi ? "Admin: Toàn hệ thống" : "Admin: All apps"}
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
              onClick={toggleTheme}
              className="ws-rail-btn h-8 w-full text-[11px]"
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
              className="ws-rail-btn h-8 w-full text-[11px]"
            >
              <GlobeMarkIcon className="h-3.5 w-3.5" />
              <span>{m.app.switchLang}</span>
            </button>
            <button
              type="button"
              data-testid="quick-help-btn"
              onClick={() => setHelpOpen(true)}
              className="ws-rail-btn h-8 w-full text-[11px]"
            >
              <span>? {isVi ? "Trợ giúp" : "Help"}</span>
            </button>
            <a
              href="/trust"
              onClick={(e) => {
                e.preventDefault();
                openPublicPage("trust");
              }}
              className="ws-rail-btn h-8 w-full text-[11px] no-underline"
            >
              <span>{isVi ? "Trạng thái" : "Status"}</span>
            </a>
          </div>

          <button
            type="button"
            data-testid="logout-btn"
            onClick={() => void handleLogout()}
            className="ws-rail-btn h-8 w-full text-xs"
          >
            <LogoutDoorIcon className="h-3.5 w-3.5" />
            <span>{m.app.logout}</span>
          </button>
        </div>
      </aside>

      <div className="flex min-w-0 flex-1 flex-col">
        {stepUpMaxAge !== null && (
          <div
            role="alert"
            data-testid="step-up-banner"
            className="border-b border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-6 py-3 text-[var(--sem-amber-text)] lg:px-10"
          >
            <div className="mx-auto flex max-w-[1400px] flex-wrap items-center justify-between gap-3">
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
            <div className="mx-auto max-w-[1400px]">
              {sessionError === "SESSION_ERROR" ? m.app.sessionError : sessionError}
            </div>
          </div>
        )}

        <main
          className={`ws-main-content mx-auto w-full flex-1 px-4 py-4 sm:px-8 sm:py-7 lg:px-10 lg:py-8 ${
            isWideWorkspace ? "max-w-[1400px]" : "max-w-[1220px]"
          }`}
        >
          <PageErrorBoundary resetKey={`${route.section}-${route.tenantId ?? ""}-${route.unitTab ?? ""}`} locale={locale}>
            {route.section === "launcher" && currentUser && (
              <WorkspaceLauncherPage
                locale={locale}
                currentUser={currentUser}
                onNavigate={(k) => selectNav(k)}
              />
            )}
            {route.section === "dashboard" && (
              <DashboardPage locale={locale} onNavigate={selectNav} />
            )}
            {route.section === "approvals" && (
              <ApprovalsPage locale={locale} currentUser={currentUser} />
            )}
            {route.section === "tenants" && (
              <UnitsListPage locale={locale} onOpenUnit={openUnitDetail} />
            )}
            {route.section === "unit-detail" && route.tenantId && (
              <UnitDetailPage
                locale={locale}
                currentUser={currentUser}
                tenantId={route.tenantId}
                activeTab={route.unitTab ?? "overview"}
                onChangeTab={(tab) => openUnitDetail(route.tenantId!, tab)}
                onBackToList={currentUser?.global ? () => selectNav("tenants") : undefined}
              />
            )}
            {route.section === "users" && (
              <PeoplePage locale={locale} currentUser={currentUser} />
            )}
            {route.section === "apps" && (
              <AppsPage locale={locale} currentUser={currentUser} />
            )}
            {route.section === "sync" && <SyncPage locale={locale} />}
            {route.section === "audit" && <AuditLogPage locale={locale} />}
            {route.section === "security" && <SecurityCenterPage locale={locale} />}
          </PageErrorBoundary>
        </main>
      </div>

      {/* Mobile Bottom Tab Bar with priority items + "Thêm" */}
      <nav
        aria-label={isVi ? "Điều hướng nhanh di động" : "Mobile bottom navigation"}
        data-testid="mobile-bottom-nav"
        className="ws-mobile-tabbar"
      >
        {mobilePrimaryTabs.map((item) => {
          const Icon = iconForNavKey(item.key);
          const isActive = activeNavKey === item.key;
          return (
            <a
              key={item.key}
              href={item.hash}
              data-testid={`mobile-tab-${item.key}`}
              aria-current={isActive ? "page" : undefined}
              onClick={(e) => {
                e.preventDefault();
                navigateHash(item.hash);
              }}
              className="ws-mobile-tab"
            >
              <span className="ws-mobile-tab-pill" aria-hidden="true">
                <Icon className="h-5 w-5" />
              </span>
              <span className="ws-mobile-tab-label">{item.label}</span>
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
          <span className="ws-mobile-tab-label">{isVi ? "Thêm" : "More"}</span>
        </button>
      </nav>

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
          <nav aria-label={isVi ? "Tất cả mục điều hướng" : "All navigation items"} className="space-y-4">
            {navGroups.map((group) => (
              <div key={group.id} className="space-y-1.5">
                <div className="px-2 text-xs font-medium text-[var(--text-muted)]">
                  {group.heading}
                </div>
                <ul className="m-0 list-none space-y-1 p-0">
                  {group.items.map((item) => {
                    const Icon = iconForNavKey(item.key);
                    const isActive = activeNavKey === item.key;
                    return (
                      <li key={item.key}>
                        <a
                          href={item.hash}
                          aria-current={isActive ? "page" : undefined}
                          onClick={(e) => {
                            e.preventDefault();
                            navigateHash(item.hash);
                          }}
                          className="ws-nav-link min-h-[44px]"
                        >
                          <Icon className="h-4 w-4 shrink-0" />
                          <span className="truncate">{item.label}</span>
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
                onClick={toggleTheme}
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

      <QuickHelpDialog
        open={helpOpen}
        section={route.section}
        sectionLabel={activeNavLabel}
        locale={locale}
        onClose={() => setHelpOpen(false)}
        onOpenTrust={() => {
          openPublicPage("trust");
        }}
      />
      <PwaInstallBanner locale={locale} />
    </div>
  );
}
