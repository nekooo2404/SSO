import {
  Component,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ErrorInfo,
  type FormEvent,
  type KeyboardEvent,
  type ReactNode
} from "react";
import { ApiError, apiClient } from "./api/client";
import type { AdminMeResponse, PublicTenantOption } from "./api/types";
import {
  executeDirectOidcPasskeyStart,
  executeDirectOidcPasswordLogin,
  isSafeRealmSlug
} from "./domain/directLogin";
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
import loginHeroBgLight from "./assets/login-hero-bg-light.jpg";
import loginHeroBgDark from "./assets/login-hero-bg.jpg";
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
const CONTINUE_APP_STORAGE_KEY = "qts_sso_continue_app";

function captureContinueAppIntent(): { appCode: string; returnTo: string | null } | null {
  if (typeof window === "undefined") return null;
  try {
    const params = new URLSearchParams(window.location.search);
    const fromUrl = params.get("continue_app")?.trim().toLowerCase();
    const rawReturn = params.get("return_to")?.trim() ?? null;
    const safeReturn =
      rawReturn && rawReturn.startsWith("/") && !rawReturn.startsWith("//") ? rawReturn : null;
    if (fromUrl && /^[a-z0-9_-]{2,32}$/.test(fromUrl)) {
      const payload = { appCode: fromUrl, returnTo: safeReturn };
      window.sessionStorage.setItem(CONTINUE_APP_STORAGE_KEY, JSON.stringify(payload));
      return payload;
    }
    const stored = window.sessionStorage.getItem(CONTINUE_APP_STORAGE_KEY);
    if (!stored) return null;
    const parsed = JSON.parse(stored) as { appCode?: string; returnTo?: string | null };
    if (parsed?.appCode && /^[a-z0-9_-]{2,32}$/.test(parsed.appCode)) {
      return { appCode: parsed.appCode, returnTo: parsed.returnTo ?? null };
    }
  } catch {
    // Ignore storage restrictions
  }
  return null;
}

function clearContinueAppIntent(): void {
  if (typeof window === "undefined") return;
  try {
    window.sessionStorage.removeItem(CONTINUE_APP_STORAGE_KEY);
  } catch {
    // Ignore storage restrictions
  }
}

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
  const [stepUpModalOpen, setStepUpModalOpen] = useState<boolean>(false);
  const [stepUpPassword, setStepUpPassword] = useState<string>("");
  const [showStepUpPassword, setShowStepUpPassword] = useState<boolean>(false);
  const [stepUpSubmitting, setStepUpSubmitting] = useState<boolean>(false);
  const [stepUpError, setStepUpError] = useState<string | null>(null);
  const [stepUpNotice, setStepUpNotice] = useState<string | null>(null);
  const stepUpPasswordInputRef = useRef<HTMLInputElement | null>(null);

  const [companyId, setCompanyId] = useState<string>(() => readRememberedCompanyId());
  const [loginEmail, setLoginEmail] = useState<string>("");
  const [loginPassword, setLoginPassword] = useState<string>("");
  const [showLoginPassword, setShowLoginPassword] = useState<boolean>(false);
  const [capsLockOn, setCapsLockOn] = useState<boolean>(false);
  const [unitPickerOpen, setUnitPickerOpen] = useState<boolean>(false);
  const [unitPickerShowAll, setUnitPickerShowAll] = useState<boolean>(false);
  const [unitPickerHighlight, setUnitPickerHighlight] = useState<number>(-1);
  const [publicTenants, setPublicTenants] = useState<PublicTenantOption[]>([]);
  const [rememberedSlug, setRememberedSlug] = useState<string>(() => readRememberedCompanyId());
  const [verifiedUnitName, setVerifiedUnitName] = useState<string | null>(null);
  const [discoveryNotice, setDiscoveryNotice] = useState<string | null>(null);
  const [discoveryNoticeTone, setDiscoveryNoticeTone] = useState<"warning" | "error">("warning");
  const [discovering, setDiscovering] = useState(false);

  const unitPickerRef = useRef<HTMLDivElement | null>(null);
  const unitInputRef = useRef<HTMLInputElement | null>(null);
  const emailInputRef = useRef<HTMLInputElement | null>(null);
  const passwordInputRef = useRef<HTMLInputElement | null>(null);
  const loginAutoFocusedRef = useRef<boolean>(false);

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

  const [resetSentFromUrl] = useState(() => {
    if (typeof window === "undefined") return false;
    return new URLSearchParams(window.location.search).get("reset_sent") === "1";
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

  // ADR-0005 Q8: Seamless Multi-Tenant Return Handshake (`?continue_app=hrm`).
  // Captures return intent before login and redirects strictly to the backend-verified
  // `applications.fqdn` launchUrl as soon as the user has a valid SSO session.
  useEffect(() => {
    const intent = captureContinueAppIntent();
    if (!intent || sessionStatus !== "authenticated" || !currentUser) return;
    const targetApp = (currentUser.entitledApps ?? []).find(
      (app) => app.productCode.toLowerCase() === intent.appCode && Boolean(app.launchUrl)
    );
    clearContinueAppIntent();
    if (!targetApp?.launchUrl) return;
    try {
      const dest = new URL(targetApp.launchUrl);
      if (intent.returnTo) {
        dest.searchParams.set("returnTo", intent.returnTo);
      }
      window.location.assign(dest.toString());
    } catch {
      // Ignore invalid URL
    }
  }, [sessionStatus, currentUser]);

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
      setStepUpNotice(null);
      setStepUpError(null);
    });
    return unsubscribe;
  }, []);

  useEffect(() => {
    if (!stepUpModalOpen) return;
    const timer = window.setTimeout(() => stepUpPasswordInputRef.current?.focus(), 0);
    return () => window.clearTimeout(timer);
  }, [stepUpModalOpen]);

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

  // Returning users with a pre-filled unit can start typing email immediately
  useEffect(() => {
    if (sessionStatus !== "unauthenticated") {
      loginAutoFocusedRef.current = false;
      return;
    }
    if (loginAutoFocusedRef.current) return;
    loginAutoFocusedRef.current = true;
    if (
      typeof document !== "undefined" &&
      document.activeElement === document.body &&
      companyId.trim() !== ""
    ) {
      emailInputRef.current?.focus();
    }
  }, [sessionStatus, companyId]);

  useEffect(() => {
    if (!unitPickerOpen) return;
    const onPointerDown = (event: MouseEvent) => {
      if (unitPickerRef.current && !unitPickerRef.current.contains(event.target as Node)) {
        setUnitPickerOpen(false);
        setUnitPickerHighlight(-1);
      }
    };
    document.addEventListener("mousedown", onPointerDown);
    return () => document.removeEventListener("mousedown", onPointerDown);
  }, [unitPickerOpen]);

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
    setStepUpError(null);
    setStepUpPassword("");
    setShowStepUpPassword(false);
    setStepUpModalOpen(true);
  }

  async function handleStepUpPasswordSubmit(e: FormEvent) {
    e.preventDefault();
    setStepUpError(null);
    if (!stepUpPassword) {
      setStepUpError(
        isVi
          ? "Vui lòng nhập mật khẩu để xác nhận lại phiên bảo mật."
          : "Enter your password to verify your security session."
      );
      stepUpPasswordInputRef.current?.focus();
      return;
    }

    const realmSlug = extractRealmSlugFromIssuer(currentUser?.issuer);
    const maxAge = stepUpMaxAge ?? 900;
    const acr = stepUpRequiredAcr || "urn:qts:loa:2";
    const promptSuffix = `?max_age=${maxAge}&acr_values=${encodeURIComponent(acr)}`;

    setStepUpSubmitting(true);
    try {
      const result = await executeDirectOidcPasswordLogin({
        realmSlug,
        username: currentUser?.email ?? "",
        password: stepUpPassword,
        promptSuffix
      });

      if (result.status === "authenticated") {
        setStepUpPassword("");
        setStepUpModalOpen(false);
        setStepUpMaxAge(null);
        setStepUpError(null);
        setStepUpNotice(
          isVi
            ? "Đã xác nhận lại bảo mật thành công. Bạn có thể thực hiện lại thao tác vừa rồi."
            : "Security verification succeeded. You can retry your previous action now."
        );
        try {
          const refreshed = await apiClient.getMe();
          setCurrentUser(refreshed);
        } catch {
          // Keep current session active
        }
        return;
      }

      if (result.status === "challenge_redirect") {
        setStepUpPassword("");
        navigateTo(result.redirectUrl);
        return;
      }

      if (result.status === "invalid_credentials") {
        setStepUpPassword("");
        setStepUpError(
          isVi
            ? "Mật khẩu chưa đúng hoặc tài khoản đang bị khóa. Vui lòng thử lại."
            : "Invalid password or locked account. Please try again."
        );
        stepUpPasswordInputRef.current?.focus();
        return;
      }

      if (result.status === "session_expired") {
        setStepUpError(
          isVi
            ? "Phiên xác thực vừa hết hạn. Vui lòng bấm Xác nhận lại."
            : "Verification session expired. Please click Verify again."
        );
        return;
      }

      setStepUpError(
        isVi
          ? "Không thể kết nối máy chủ xác thực. Vui lòng thử lại."
          : "Could not reach the authentication server. Please try again."
      );
    } finally {
      setStepUpSubmitting(false);
    }
  }

  async function resolveLoginRealmSlug(rawUnit: string, rawEmail: string): Promise<string | null> {
    const unit = rawUnit.trim();
    const email = rawEmail.trim();
    const loweredUnit = unit.toLowerCase();
    const loweredEmail = email.toLowerCase();

    // Unified 3-row entry for ALL users including Superadmin & Platform Security Approver:
    // Entering "superadmin" or "security_approver" in Row 2 (or "platform" in Row 1) always routes
    // to the platform realm, even if a tenant unit was previously remembered in Row 1.
    const isPlatformOperatorUsername =
      loweredEmail === "superadmin" ||
      loweredEmail === "security_approver" ||
      loweredEmail === "platform_security_approver" ||
      loweredEmail === "secadmin";
    if (
      isPlatformOperatorUsername ||
      loweredUnit === "platform" ||
      loweredUnit === "superadmin" ||
      loweredUnit === "security_approver"
    ) {
      return "platform";
    }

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

    if (loweredEmail === "platform") {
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
    setDiscoveryNoticeTone("warning");
    const promptSuffix = loggedOutFromUrl ? "?prompt=login" : "";
    const rawUnit = companyId.trim();
    const rawEmail = loginEmail.trim();
    const effectiveUsername = rawEmail || (rawUnit.includes("@") ? rawUnit : "");
    const hasPassword = loginPassword.length > 0;

    // Resolve unit first when user typed an email into Row 1 or needs unit discovery
    if (!effectiveUsername) {
      if (rawUnit) {
        const resolved = await resolveLoginRealmSlug(rawUnit, rawEmail);
        if (!resolved) {
          return;
        }
      }
      setDiscoveryNoticeTone("error");
      setDiscoveryNotice(
        isVi
          ? "Vui lòng nhập email hoặc tên đăng nhập trước khi bấm Đăng nhập."
          : "Enter your email or username before signing in."
      );
      emailInputRef.current?.focus();
      return;
    }

    const realmSlug = await resolveLoginRealmSlug(rawUnit, rawEmail);
    if (!realmSlug) {
      return;
    }

    // If user typed their work email into Row 1, move it neatly to Row 2 after unit discovery
    if (!rawEmail && rawUnit.includes("@")) {
      setLoginEmail(rawUnit);
    }

    if (!hasPassword) {
      setDiscoveryNoticeTone("error");
      setDiscoveryNotice(
        isVi
          ? "Vui lòng nhập mật khẩu để đăng nhập."
          : "Enter your password to sign in."
      );
      passwordInputRef.current?.focus();
      return;
    }

    setDiscovering(true);
    const result = await executeDirectOidcPasswordLogin({
      realmSlug,
      username: effectiveUsername,
      password: loginPassword,
      promptSuffix
    });

    if (result.status === "authenticated") {
      navigateTo(result.redirectUrl);
      return;
    }
    if (result.status === "challenge_redirect") {
      navigateTo(result.redirectUrl);
      return;
    }
    setDiscovering(false);
    if (result.status === "invalid_credentials") {
      setLoginPassword("");
      setDiscoveryNoticeTone("error");
      setDiscoveryNotice(
        isVi
          ? "Sai tài khoản, mật khẩu hoặc tài khoản đang bị khóa. Vui lòng kiểm tra lại."
          : "Invalid username, password, or locked account. Please try again."
      );
      passwordInputRef.current?.focus();
      return;
    }
    if (result.status === "session_expired") {
      setDiscoveryNoticeTone("warning");
      setDiscoveryNotice(
        isVi
          ? "Phiên đăng nhập vừa hết hạn. Vui lòng bấm Đăng nhập lại."
          : "Your sign-in session expired. Please click Sign in again."
      );
      return;
    }
    if (result.status === "invalid_unit") {
      setDiscoveryNoticeTone("error");
      setDiscoveryNotice(
        isVi
          ? `Không tìm thấy đơn vị "${realmSlug}" hoặc đơn vị chưa được kích hoạt.`
          : `Unit "${realmSlug}" was not found or is not active.`
      );
      return;
    }
    setDiscoveryNoticeTone("error");
    setDiscoveryNotice(
      isVi
        ? "Không thể kết nối máy chủ xác thực. Vui lòng thử lại."
        : "Could not reach the authentication server. Please try again."
    );
  }

  async function handlePasskeyShortcut() {
    setDiscoveryNotice(null);
    setDiscoveryNoticeTone("warning");
    const promptSuffix = loggedOutFromUrl ? "?prompt=login" : "";
    const realmSlug = await resolveLoginRealmSlug(companyId, loginEmail);
    if (!realmSlug) {
      return;
    }
    setDiscovering(true);
    const result = await executeDirectOidcPasskeyStart({ realmSlug, promptSuffix });
    if (result.status === "authenticated" || result.status === "challenge_redirect") {
      navigateTo(result.redirectUrl);
      return;
    }
    setDiscovering(false);
    if (result.status === "invalid_unit") {
      setDiscoveryNoticeTone("error");
      setDiscoveryNotice(
        isVi
          ? `Không tìm thấy đơn vị "${realmSlug}" hoặc đơn vị chưa được kích hoạt.`
          : `Unit "${realmSlug}" was not found or is not active.`
      );
      return;
    }
    if (result.status === "passkey_unavailable") {
      setDiscoveryNoticeTone("warning");
      setDiscoveryNotice(
        isVi
          ? "Đơn vị này chưa hỗ trợ đăng nhập trực tiếp bằng Passkey. Vui lòng nhập email và mật khẩu."
          : "Direct Passkey sign-in is not available for this unit. Please sign in with email and password."
      );
      passwordInputRef.current?.focus();
      return;
    }
    setDiscoveryNoticeTone("error");
    setDiscoveryNotice(
      isVi
        ? "Không thể khởi tạo Passkey. Vui lòng thử lại hoặc đăng nhập bằng mật khẩu."
        : "Could not start Passkey sign-in. Please try again or use your password."
    );
  }

  async function handleForgotPasswordShortcut() {
    setDiscoveryNotice(null);
    const realmSlug = await resolveLoginRealmSlug(companyId, loginEmail);
    if (!realmSlug) {
      return;
    }
    navigateTo(`/realms/${encodeURIComponent(realmSlug)}/login-actions/reset-credentials?client_id=admin-portal`);
  }

  function handleForgetRememberedUnit() {
    setCompanyId("");
    setRememberedSlug("");
    setVerifiedUnitName(null);
    setDiscoveryNotice(null);
    saveRememberedCompanyId("");
    setUnitPickerShowAll(true);
    setUnitPickerOpen(publicTenants.length > 0);
    setUnitPickerHighlight(-1);
    unitInputRef.current?.focus();
  }

  function handleSelectUnitOption(unit: PublicTenantOption) {
    setCompanyId(unit.unitCode);
    setVerifiedUnitName(unit.displayName);
    setDiscoveryNotice(null);
    setUnitPickerOpen(false);
    setUnitPickerHighlight(-1);
    emailInputRef.current?.focus();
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

  if (sessionStatus === "error") {
    return (
      <div className="flex min-h-dvh items-center justify-center bg-[var(--surface-canvas)] p-6">
        <section
          role="alert"
          data-testid="session-error-view"
          className="wm-card w-full max-w-md space-y-4 p-6 text-center"
        >
          <div className="mx-auto flex justify-center">
            <QtsBrandMark size={36} />
          </div>
          <h1 className="m-0 text-lg font-semibold text-[var(--text-primary)]">
            {isVi ? "Không thể kết nối máy chủ xác thực" : "Unable to reach authentication server"}
          </h1>
          <p className="m-0 text-sm text-[var(--text-secondary)]">
            {sessionError && sessionError !== "SESSION_ERROR"
              ? sessionError
              : isVi
                ? "Phiên làm việc hiện chưa kiểm tra được do lỗi kết nối tạm thời. Vui lòng thử tải lại."
                : "Your session could not be verified due to a temporary network error. Please try again."}
          </p>
          <div className="flex flex-wrap items-center justify-center gap-2 pt-1">
            <button
              type="button"
              onClick={() => window.location.reload()}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {isVi ? "Thử lại" : "Retry"}
            </button>
            <button
              type="button"
              onClick={() => {
                setSessionError(null);
                setSessionStatus("unauthenticated");
              }}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {isVi ? "Về trang đăng nhập" : "Go to sign in"}
            </button>
          </div>
        </section>
      </div>
    );
  }

  if (sessionStatus === "unauthenticated") {
    const hasUnitValue = companyId.trim() !== "" || rememberedSlug !== "";
    const unitQuery = unitPickerShowAll ? "" : companyId.trim().toLowerCase();
    const filteredUnits = unitQuery
      ? publicTenants.filter(
          (unit) =>
            unit.unitCode.toLowerCase().includes(unitQuery) ||
            unit.displayName.toLowerCase().includes(unitQuery)
        )
      : publicTenants;

    function handleUnitInputKeyDown(e: KeyboardEvent<HTMLInputElement>) {
      if (publicTenants.length === 0) return;
      if (e.key === "ArrowDown") {
        e.preventDefault();
        if (!unitPickerOpen) {
          setUnitPickerOpen(true);
          setUnitPickerShowAll(true);
          setUnitPickerHighlight(0);
        } else if (filteredUnits.length > 0) {
          setUnitPickerHighlight((prev) => (prev + 1) % filteredUnits.length);
        }
      } else if (e.key === "ArrowUp" && unitPickerOpen && filteredUnits.length > 0) {
        e.preventDefault();
        setUnitPickerHighlight((prev) => (prev <= 0 ? filteredUnits.length - 1 : prev - 1));
      } else if (e.key === "Enter" && unitPickerOpen && unitPickerHighlight >= 0 && filteredUnits[unitPickerHighlight]) {
        e.preventDefault();
        handleSelectUnitOption(filteredUnits[unitPickerHighlight]);
      } else if (e.key === "Escape" && unitPickerOpen) {
        e.preventDefault();
        setUnitPickerOpen(false);
        setUnitPickerHighlight(-1);
      }
    }

    function syncCapsLock(e: KeyboardEvent<HTMLInputElement>) {
      if (typeof e.getModifierState === "function") {
        setCapsLockOn(e.getModifierState("CapsLock"));
      }
    }

    return (
      <div className="auth-shell">
        <aside className="auth-brand-panel" aria-label={m.app.brandTitle}>
          <img
            src={loginHeroBgLight}
            alt=""
            aria-hidden="true"
            className="auth-brand-artwork auth-brand-artwork-light hidden lg:block"
          />
          <img
            src={loginHeroBgDark}
            alt=""
            aria-hidden="true"
            className="auth-brand-artwork auth-brand-artwork-dark hidden lg:block"
          />
          <div className="auth-brand-scrim hidden lg:block" aria-hidden="true" />

          <div className="auth-brand-content flex items-center justify-between gap-3">
            <div className="flex min-w-0 items-center gap-3">
              <div className="auth-brand-logo-badge">
                <QtsBrandMark size={36} />
              </div>
              <div className="min-w-0">
                <div className="truncate text-sm font-semibold leading-tight tracking-tight text-[var(--text-primary)]">
                  {m.app.brandTitle}
                </div>
                <div className="truncate text-xs text-[var(--text-secondary)]">
                  {m.app.brandSubtitle}
                </div>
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

          <div className="auth-brand-content hidden lg:block max-w-[30ch] my-auto py-10">
            <div
              className="auth-brand-accent-bar mb-5 h-0.5 w-10 rounded-full"
              aria-hidden="true"
            />
            <h2 className="auth-brand-headline m-0 text-[1.5rem] font-semibold leading-[1.32] tracking-[-0.025em] [text-wrap:balance]">
              {m.app.loginBrandHeadline}
            </h2>
            <p className="auth-brand-desc mt-3.5 mb-0 text-[0.875rem] leading-relaxed">
              {m.app.loginBrandDescription}
            </p>
          </div>

          <div className="auth-brand-content hidden lg:flex flex-col gap-2 text-xs text-[var(--text-secondary)]">
            <div className="flex items-center justify-between gap-3">
              <span className="font-medium text-[var(--text-primary)]">{m.app.loginFooterHint}</span>
              <a
                href="/trust"
                data-testid="login-trust-link"
                onClick={(e) => {
                  e.preventDefault();
                  openPublicPage("trust");
                }}
                className="auth-brand-trust-link shrink-0 font-medium no-underline hover:underline"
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
                className="auth-brand-legal-link no-underline hover:underline"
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
                className="auth-brand-legal-link no-underline hover:underline"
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
              className="wm-enter auth-focal-card w-full max-w-[448px] p-7 sm:p-9"
            >
              <h1 className="m-0 text-[clamp(1.625rem,1.25rem+1.4vw,2rem)] font-semibold leading-[1.15] tracking-[-0.03em] text-[var(--text-primary)] [text-wrap:balance]">
                {m.app.loginTitle}
              </h1>
              <p className="mt-1.5 mb-0 text-sm text-[var(--text-secondary)]">
                {isVi
                  ? "Sử dụng tài khoản doanh nghiệp của bạn."
                  : "Sign in with your enterprise account."}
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

              {resetSentFromUrl && !authErrorFromUrl && (
                <div
                  role="status"
                  data-testid="login-reset-sent-notice"
                  className="wm-alert-success mt-5 flex items-start gap-2.5 px-3.5 py-2.5 text-xs leading-relaxed"
                >
                  <CheckMarkIcon className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>
                    {isVi
                      ? "Nếu tài khoản hợp lệ, hướng dẫn đặt lại mật khẩu đã được gửi tới email của bạn. Hãy kiểm tra cả hộp thư rác (Spam)."
                      : "If the account is valid, password reset instructions have been sent to your email. Please check your spam folder as well."}
                  </span>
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
                <div ref={unitPickerRef} className="relative">
                  <div className="mb-1.5 flex items-center justify-between gap-2">
                    <label
                      htmlFor="login-company-id"
                      className="block text-[0.8125rem] font-medium text-[var(--text-primary)]"
                    >
                      {isVi ? "Đơn vị" : "Unit"}
                    </label>
                    <span className="text-[11px] text-[var(--text-muted)]">
                      {isVi ? "Tùy chọn" : "Optional"}
                    </span>
                  </div>
                  <div className="auth-field-wrap pr-1.5">
                    <span className="auth-field-icon" aria-hidden="true">
                      <BuildingIcon className="h-4 w-4" />
                    </span>
                    <input
                      ref={unitInputRef}
                      id="login-company-id"
                      name="companyId"
                      type="text"
                      role={publicTenants.length > 0 ? "combobox" : undefined}
                      aria-expanded={publicTenants.length > 0 ? unitPickerOpen : undefined}
                      aria-controls={publicTenants.length > 0 ? "login-unit-listbox" : undefined}
                      aria-autocomplete={publicTenants.length > 0 ? "list" : undefined}
                      data-testid="login-company-id-input"
                      value={companyId}
                      onFocus={() => {
                        if (publicTenants.length > 0 && companyId.trim() === "") {
                          setUnitPickerShowAll(true);
                          setUnitPickerOpen(true);
                        }
                      }}
                      onChange={(e) => {
                        setCompanyId(e.target.value);
                        setDiscoveryNotice(null);
                        if (publicTenants.length > 0) {
                          setUnitPickerShowAll(false);
                          setUnitPickerOpen(true);
                          setUnitPickerHighlight(-1);
                        }
                      }}
                      onKeyDown={handleUnitInputKeyDown}
                      autoComplete="organization"
                      autoCorrect="off"
                      autoCapitalize="none"
                      spellCheck={false}
                      enterKeyHint="next"
                      placeholder={
                        publicTenants.length > 0
                          ? isVi
                            ? "Chọn hoặc nhập mã đơn vị"
                            : "Select or enter unit ID"
                          : isVi
                            ? "Nhập mã đơn vị (vd: qts)"
                            : "Enter unit ID (e.g. qts)"
                      }
                      className="auth-field-input"
                    />
                    <div className="flex shrink-0 items-center gap-1">
                      {verifiedUnitName && (
                        <span
                          data-testid="verified-unit-pill"
                          title={verifiedUnitName}
                          className="inline-flex max-w-[7.5rem] items-center gap-1.5 rounded-md bg-[var(--sem-green-bg)] px-2 py-0.5 text-[11px] font-medium text-[var(--sem-green-text)]"
                        >
                          <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--sem-green-dot)]" aria-hidden="true" />
                          <span className="truncate">{verifiedUnitName}</span>
                        </span>
                      )}
                      {hasUnitValue && (
                        <button
                          type="button"
                          data-testid="clear-company-id-btn"
                          aria-label={isVi ? "Xóa đơn vị" : "Clear unit"}
                          title={isVi ? "Xóa đơn vị" : "Clear unit"}
                          onClick={handleForgetRememberedUnit}
                          className="auth-inline-btn"
                        >
                          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                            <path d="M18 6 6 18" />
                            <path d="m6 6 12 12" />
                          </svg>
                        </button>
                      )}
                      {publicTenants.length > 0 && (
                        <button
                          type="button"
                          data-testid="unit-picker-toggle-btn"
                          aria-label={isVi ? "Chọn đơn vị" : "Choose unit"}
                          aria-expanded={unitPickerOpen}
                          onClick={() => {
                            const next = !unitPickerOpen;
                            setUnitPickerOpen(next);
                            if (next) {
                              setUnitPickerShowAll(true);
                              setUnitPickerHighlight(-1);
                            }
                          }}
                          className="auth-inline-btn"
                        >
                          <svg
                            width="15"
                            height="15"
                            viewBox="0 0 20 20"
                            fill="none"
                            stroke="currentColor"
                            strokeWidth="1.7"
                            strokeLinecap="round"
                            strokeLinejoin="round"
                            aria-hidden="true"
                            className={`transition-transform duration-150 ${unitPickerOpen ? "rotate-180" : ""}`}
                          >
                            <path d="m6 8 4 4 4-4" />
                          </svg>
                        </button>
                      )}
                    </div>
                  </div>

                  {unitPickerOpen && filteredUnits.length > 0 && (
                    <div
                      id="login-unit-listbox"
                      role="listbox"
                      data-testid="unit-picker-popover"
                      aria-label={isVi ? "Danh sách đơn vị" : "Units"}
                      className="auth-unit-popover"
                    >
                      {filteredUnits.map((unit, idx) => {
                        const isSelected = unit.unitCode.toLowerCase() === companyId.trim().toLowerCase();
                        const isHighlighted = idx === unitPickerHighlight;
                        return (
                          <button
                            key={unit.id}
                            type="button"
                            role="option"
                            aria-selected={isSelected}
                            data-testid={`unit-option-${unit.unitCode}`}
                            onMouseDown={(e) => e.preventDefault()}
                            onMouseEnter={() => setUnitPickerHighlight(idx)}
                            onClick={() => handleSelectUnitOption(unit)}
                            className={`apple-select-option ${
                              isSelected ? "apple-select-option-selected" : ""
                            } ${isHighlighted ? "apple-select-option-active" : ""}`}
                          >
                            <span className="flex min-w-0 items-center gap-2">
                              <span className="truncate font-medium">{unit.displayName}</span>
                              <span className="shrink-0 rounded bg-[var(--surface-inset)] px-1.5 py-0.5 font-mono text-[11px] font-normal text-[var(--text-muted)]">
                                {unit.unitCode}
                              </span>
                            </span>
                            {isSelected && (
                              <svg width="14" height="14" viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" className="shrink-0">
                                <path d="M5 10.5 8.5 14 15 6.5" />
                              </svg>
                            )}
                          </button>
                        );
                      })}
                    </div>
                  )}
                </div>

                {/* Hàng 2: Email / Tên đăng nhập */}
                <div>
                  <label
                    htmlFor="login-email"
                    className="mb-1.5 block text-[0.8125rem] font-medium text-[var(--text-primary)]"
                  >
                    {isVi ? "Email hoặc tên đăng nhập" : "Email or username"}
                  </label>
                  <div className="auth-field-wrap pr-1.5">
                    <span className="auth-field-icon" aria-hidden="true">
                      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
                        <circle cx="12" cy="8" r="4" />
                        <path d="M5 20a7 7 0 0 1 14 0" />
                      </svg>
                    </span>
                    <input
                      ref={emailInputRef}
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
                      placeholder={isVi ? "ten@congty.vn" : "name@company.vn"}
                      className="auth-field-input"
                    />
                    {loginEmail.length > 0 && (
                      <button
                        type="button"
                        aria-label={isVi ? "Xóa email" : "Clear email"}
                        onClick={() => {
                          setLoginEmail("");
                          setDiscoveryNotice(null);
                          emailInputRef.current?.focus();
                        }}
                        className="auth-inline-btn"
                      >
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                          <path d="M18 6 6 18" />
                          <path d="m6 6 12 12" />
                        </svg>
                      </button>
                    )}
                  </div>
                </div>

                {/* Hàng 3: Mật khẩu */}
                <div>
                  <div className="mb-1.5 flex items-center justify-between gap-2">
                    <label
                      htmlFor="login-password"
                      className="block text-[0.8125rem] font-medium text-[var(--text-primary)]"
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
                  <div className="auth-field-wrap pr-1.5">
                    <span className="auth-field-icon" aria-hidden="true">
                      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
                        <rect width="16" height="11" x="4" y="10" rx="2.5" />
                        <path d="M8 10V7a4 4 0 0 1 8 0v3" />
                      </svg>
                    </span>
                    <input
                      ref={passwordInputRef}
                      id="login-password"
                      name="password"
                      type={showLoginPassword ? "text" : "password"}
                      data-testid="login-password-input"
                      value={loginPassword}
                      onChange={(e) => {
                        setLoginPassword(e.target.value);
                        setDiscoveryNotice(null);
                      }}
                      onKeyDown={syncCapsLock}
                      onKeyUp={syncCapsLock}
                      onBlur={() => setCapsLockOn(false)}
                      autoComplete="current-password"
                      enterKeyHint="go"
                      placeholder={isVi ? "Nhập mật khẩu" : "Enter password"}
                      className="auth-field-input"
                    />
                    <div className="flex shrink-0 items-center gap-1">
                      {capsLockOn && (
                        <span
                          role="status"
                          className="rounded bg-[var(--sem-amber-bg)] px-1.5 py-0.5 text-[10px] font-semibold tracking-wide text-[var(--sem-amber-text)]"
                        >
                          CAPS
                        </span>
                      )}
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
                        className="auth-inline-btn"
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
                </div>

                {discoveryNotice && (
                  <p
                    role={discoveryNoticeTone === "error" ? "alert" : "status"}
                    data-testid="email-discovery-notice"
                    className={
                      discoveryNoticeTone === "error"
                        ? "wm-alert-error m-0 px-3.5 py-2.5 text-xs leading-relaxed"
                        : "m-0 rounded-[10px] border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-3.5 py-2.5 text-xs leading-relaxed text-[var(--sem-amber-text)]"
                    }
                  >
                    {discoveryNotice}
                  </p>
                )}

                <div className="space-y-3 pt-1.5">
                  <button
                    type="submit"
                    disabled={discovering}
                    data-testid="login-platform-btn"
                    className="wm-btn-primary h-11 w-full rounded-[10px] text-[0.9375rem] font-semibold"
                  >
                    {discovering && (
                      <svg className="h-4 w-4 animate-spin" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                        <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="3" />
                        <path className="opacity-90" fill="currentColor" d="M4 12a8 8 0 0 1 8-8v3a5 5 0 0 0-5 5H4Z" />
                      </svg>
                    )}
                    {discovering
                      ? isVi
                        ? "Đang đăng nhập..."
                        : "Signing in..."
                      : ["superadmin", "security_approver", "platform_security_approver", "secadmin"].includes(
                            loginEmail.trim().toLowerCase()
                          )
                        ? isVi
                          ? "Đăng nhập"
                          : "Sign in"
                        : verifiedUnitName
                          ? isVi
                            ? `Đăng nhập vào ${verifiedUnitName}`
                            : `Sign in to ${verifiedUnitName}`
                          : isVi
                            ? "Đăng nhập"
                            : "Sign in"}
                  </button>

                  <div className="auth-divider" aria-hidden="true">
                    <span>{isVi ? "hoặc" : "or"}</span>
                  </div>

                  <button
                    type="button"
                    disabled={discovering}
                    data-testid="login-passkey-btn"
                    onClick={() => void handlePasskeyShortcut()}
                    className="wm-btn-secondary h-11 w-full rounded-[10px] text-[0.8125rem] font-medium"
                  >
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                      <circle cx="8.5" cy="11.5" r="4" />
                      <path d="M12.5 11.5H21" />
                      <path d="M18 11.5v3" />
                      <path d="M15.5 11.5v2" />
                    </svg>
                    {isVi
                      ? "Dùng Passkey (Windows Hello / Touch ID)"
                      : "Use Passkey (Windows Hello / Touch ID)"}
                  </button>
                </div>
              </form>

              <div className="mt-6 flex flex-wrap items-center justify-center gap-2.5 border-t border-[var(--border-subtle)] pt-4 text-[11px] text-[var(--text-muted)] lg:hidden">
                <a
                  href="/trust"
                  onClick={(e) => {
                    e.preventDefault();
                    openPublicPage("trust");
                  }}
                  className="font-medium text-[var(--text-secondary)] no-underline hover:text-[var(--accent-primary)] hover:underline"
                >
                  {isVi ? "Trạng thái hệ thống" : "System status"}
                </a>
                <span aria-hidden="true">·</span>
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

        {stepUpNotice && stepUpMaxAge === null && (
          <div
            role="status"
            data-testid="step-up-success-notice"
            className="border-b border-[var(--sem-green-border)] bg-[var(--sem-green-bg)] px-6 py-2.5 text-xs text-[var(--sem-green-text)] lg:px-10"
          >
            <div className="mx-auto flex max-w-[1400px] items-center justify-between gap-3">
              <div className="flex items-center gap-2">
                <CheckMarkIcon className="h-4 w-4 shrink-0" />
                <span>{stepUpNotice}</span>
              </div>
              <button
                type="button"
                onClick={() => setStepUpNotice(null)}
                className="wm-btn-secondary h-7 px-2.5 text-[11px]"
              >
                {m.app.dismiss}
              </button>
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
              <UnitsListPage
                locale={locale}
                canManageUnits={currentUser?.role === "GLOBAL_ADMIN"}
                onOpenUnit={openUnitDetail}
              />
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

      <ModalDialog
        open={stepUpModalOpen}
        title={m.app.stepUpTitle}
        subtitle={
          currentUser
            ? `${currentUser.email ?? currentUser.subject} · ${extractRealmSlugFromIssuer(currentUser.issuer)}`
            : undefined
        }
        size="md"
        closeLabel={m.common.close}
        testId="step-up-modal"
        preventDismiss={stepUpSubmitting}
        onClose={() => {
          if (stepUpSubmitting) return;
          setStepUpModalOpen(false);
          setStepUpPassword("");
          setStepUpError(null);
        }}
      >
        <form onSubmit={(e) => void handleStepUpPasswordSubmit(e)} className="space-y-4">
          <p className="m-0 text-xs leading-relaxed text-[var(--text-secondary)]">
            {isVi
              ? "Nhập lại mật khẩu để xác nhận thao tác bảo mật ngay tại đây — không cần chuyển sang trang đăng nhập khác."
              : "Re-enter your password to confirm this sensitive action right here without leaving the portal."}
          </p>

          <div>
            <label
              htmlFor="step-up-password-input"
              className="mb-1.5 block text-[0.8125rem] font-medium text-[var(--text-primary)]"
            >
              {isVi ? "Mật khẩu" : "Password"}
            </label>
            <div className="auth-field-wrap pr-1.5">
              <input
                ref={stepUpPasswordInputRef}
                id="step-up-password-input"
                type={showStepUpPassword ? "text" : "password"}
                data-testid="step-up-password-input"
                value={stepUpPassword}
                onChange={(e) => {
                  setStepUpPassword(e.target.value);
                  setStepUpError(null);
                }}
                autoComplete="current-password"
                placeholder={isVi ? "Nhập mật khẩu hiện tại" : "Enter your current password"}
                className="auth-field-input pl-3"
              />
              <button
                type="button"
                onClick={() => setShowStepUpPassword((prev) => !prev)}
                aria-label={
                  showStepUpPassword
                    ? isVi
                      ? "Ẩn mật khẩu"
                      : "Hide password"
                    : isVi
                      ? "Hiện mật khẩu"
                      : "Show password"
                }
                className="auth-inline-btn"
              >
                {showStepUpPassword ? (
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

          {stepUpError && (
            <p
              role="alert"
              data-testid="step-up-error"
              className="wm-alert-error m-0 px-3 py-2 text-xs leading-relaxed"
            >
              {stepUpError}
            </p>
          )}

          <div className="flex items-center justify-end gap-2 pt-1">
            <button
              type="button"
              disabled={stepUpSubmitting}
              onClick={() => {
                setStepUpModalOpen(false);
                setStepUpPassword("");
                setStepUpError(null);
              }}
              className="wm-btn-secondary h-9 px-3.5 text-xs"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              disabled={stepUpSubmitting}
              data-testid="step-up-submit-btn"
              className="wm-btn-primary h-9 px-4 text-xs font-semibold"
            >
              {stepUpSubmitting
                ? isVi
                  ? "Đang xác nhận..."
                  : "Verifying..."
                : m.app.stepUpReauthButton}
            </button>
          </div>
        </form>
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
