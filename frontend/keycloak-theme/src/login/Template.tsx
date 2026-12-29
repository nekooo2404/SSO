import { useEffect, useState, type ReactNode } from "react";
import qtsLogo from "../assets/qts-logo.png";
import { getMessages, localizeKeycloakMessage, resolveLang } from "./i18n";

interface TemplateProps {
  kcContext: any;
  title: string;
  subtitle?: string;
  children: ReactNode;
  hideGlobalAlert?: boolean;
}

function SunIcon() {
  return (
    <svg
      width="14"
      height="14"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.6"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <circle cx="12" cy="12" r="4" />
      <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41" />
    </svg>
  );
}

function MoonIcon() {
  return (
    <svg
      width="14"
      height="14"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.6"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z" />
    </svg>
  );
}

interface PublicTenantBranding {
  matched: boolean;
  tenantSlug?: string | null;
  displayName?: string | null;
  logoUrl?: string | null;
  primaryColor?: string | null;
}

function hexContrastOnWhite(hex?: string | null): number {
  if (!hex || !/^#[0-9a-fA-F]{6}$/.test(hex.trim())) return 0;
  const clean = hex.trim().slice(1);
  const r = parseInt(clean.slice(0, 2), 16) / 255;
  const g = parseInt(clean.slice(2, 4), 16) / 255;
  const b = parseInt(clean.slice(4, 6), 16) / 255;
  const lin = (c: number) => (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
  const lum = 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
  return (1.0 + 0.05) / (lum + 0.05);
}

function isSafeBrandLogo(url?: string | null): boolean {
  if (!url) return false;
  const trimmed = url.trim();
  return (trimmed.startsWith("https://") || trimmed.startsWith("/")) && !trimmed.startsWith("//") && !trimmed.includes("\\");
}

function darkenHex(hex: string, factor = 0.84): string {
  const clean = hex.trim().slice(1);
  const clamp = (v: number) => Math.max(0, Math.min(255, Math.round(v * factor)));
  const r = clamp(parseInt(clean.slice(0, 2), 16)).toString(16).padStart(2, "0");
  const g = clamp(parseInt(clean.slice(2, 4), 16)).toString(16).padStart(2, "0");
  const b = clamp(parseInt(clean.slice(4, 6), 16)).toString(16).padStart(2, "0");
  return `#${r}${g}${b}`;
}

export function Template({
  kcContext,
  title,
  subtitle,
  children,
  hideGlobalAlert = false
}: TemplateProps) {
  const currentTag = kcContext.locale?.currentLanguageTag ?? "vi";
  const lang = resolveLang(currentTag);
  const t = getMessages(currentTag);
  const [theme, setTheme] = useState<"light" | "dark">("light");
  const [logoFailed, setLogoFailed] = useState(false);
  const [tenantLogoFailed, setTenantLogoFailed] = useState(false);
  const [tenantBranding, setTenantBranding] = useState<PublicTenantBranding | null>(null);

  const supportedLocales: Array<{ languageTag: string; label: string; url: string }> =
    kcContext.locale?.supported ?? [
      { languageTag: "vi", label: "Tiếng Việt", url: "?kc_locale=vi" },
      { languageTag: "en", label: "English", url: "?kc_locale=en" }
    ];

  const rawRealmName = String(kcContext.realm?.name ?? "").toLowerCase();

  useEffect(() => {
    if (!rawRealmName || rawRealmName === "platform" || rawRealmName === "master") {
      return;
    }
    let cancelled = false;
    fetch(`/api/v1/public/branding?realm=${encodeURIComponent(rawRealmName)}`, {
      headers: { Accept: "application/json" }
    })
      .then((res) => (res.ok ? res.json() : null))
      .then((data: PublicTenantBranding | null) => {
        if (!cancelled && data?.matched) {
          setTenantBranding(data);
        }
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [rawRealmName]);

  useEffect(() => {
    if (typeof document !== "undefined") {
      document.documentElement.lang = lang;
      if (document.documentElement.dataset.theme && document.documentElement.dataset.theme !== theme) {
        document.documentElement.classList.add("theme-switching");
        document.documentElement.dataset.theme = theme;
        if (typeof window !== "undefined" && typeof window.requestAnimationFrame === "function") {
          window.requestAnimationFrame(() => {
            window.requestAnimationFrame(() => {
              document.documentElement.classList.remove("theme-switching");
            });
          });
        } else {
          document.documentElement.classList.remove("theme-switching");
        }
      } else {
        document.documentElement.dataset.theme = theme;
      }
      const accent = tenantBranding?.primaryColor;
      if (accent && hexContrastOnWhite(accent) >= 4.5 && theme === "light") {
        document.documentElement.style.setProperty("--accent-primary", accent);
        document.documentElement.style.setProperty("--accent-primary-hover", darkenHex(accent));
      } else {
        document.documentElement.style.removeProperty("--accent-primary");
        document.documentElement.style.removeProperty("--accent-primary-hover");
      }
    }
  }, [lang, theme, tenantBranding]);

  const realmLabel =
    tenantBranding?.displayName ||
    (rawRealmName === "platform" || !kcContext.realm?.displayName
      ? rawRealmName === "platform"
        ? t.platformWorkspaceLabel
        : kcContext.realm?.displayName || kcContext.realm?.name || t.brandName
      : kcContext.realm.displayName);

  const showTenantCoLogo =
    Boolean(tenantBranding?.matched) &&
    isSafeBrandLogo(tenantBranding?.logoUrl) &&
    !tenantLogoFailed;

  const message = kcContext.message;
  const localizedSummary = message?.summary
    ? localizeKeycloakMessage(String(message.summary), lang)
    : "";

  return (
    <div className="auth-shell">
      <aside className="auth-brand-panel" aria-label={t.brandName}>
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
            {/* QTS-First Co-branding Lockup: QTS logo is always prominently anchored */}
            <div className="flex h-8 w-8 shrink-0 items-center justify-center">
              {!logoFailed ? (
                <img
                  src={qtsLogo}
                  alt="QTS"
                  className="h-8 w-8 object-contain"
                  onError={() => setLogoFailed(true)}
                />
              ) : (
                <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-[#1d4ed8] text-sm font-semibold text-white">
                  Q
                </span>
              )}
            </div>
            {showTenantCoLogo && tenantBranding?.logoUrl && (
              <>
                <span className="text-xs font-semibold text-[var(--text-secondary)]" aria-hidden="true">×</span>
                <img
                  src={tenantBranding.logoUrl}
                  alt={realmLabel}
                  className="h-7 w-7 shrink-0 rounded-md border border-[var(--border-subtle)] bg-white p-0.5 object-contain"
                  onError={() => setTenantLogoFailed(true)}
                />
              </>
            )}
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold leading-tight tracking-tight text-[var(--text-primary)]">
                {t.brandName}
              </div>
              <div className="truncate text-xs text-[var(--text-secondary)]">{realmLabel}</div>
            </div>
          </div>

          {/* Compact mobile controls right inside the top brand bar (< lg) */}
          <div className="flex shrink-0 items-center gap-1.5 lg:hidden">
            <button
              type="button"
              onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
              aria-label={theme === "light" ? t.themeDark : t.themeLight}
              className="sso-btn-secondary h-10 w-10 p-0"
            >
              {theme === "light" ? <MoonIcon /> : <SunIcon />}
            </button>
            {supportedLocales
              .filter((loc) => !loc.languageTag.toLowerCase().startsWith(lang))
              .slice(0, 1)
              .map((loc) => (
                <a
                  key={loc.languageTag}
                  href={loc.url}
                  className="sso-btn-secondary h-10 px-2.5 text-xs font-semibold no-underline"
                >
                  {loc.languageTag.toUpperCase().slice(0, 2)}
                </a>
              ))}
          </div>
        </div>

        <div className="auth-brand-content hidden lg:block max-w-[34ch] my-auto py-10">
          <p className="m-0 mb-3 text-xs font-medium text-[var(--accent-primary)]">
            {t.signingIntoUnit}: {realmLabel}
          </p>
          <div className="mb-5 h-0.5 w-9 rounded-full bg-[var(--accent-primary)]/40" aria-hidden="true" />
          <h2 className="m-0 text-[1.375rem] font-medium leading-[1.35] tracking-[-0.02em] text-[var(--text-primary)] [text-wrap:balance]">
            {t.brandHeadline}
          </h2>
          <p className="mt-3.5 mb-0 text-[0.84375rem] leading-relaxed text-[var(--text-secondary)]">
            {t.brandDescription}
          </p>
        </div>

        <div className="auth-brand-content hidden lg:flex items-center justify-between gap-3 text-xs text-[var(--text-secondary)]">
          <span>{t.footerNotice}</span>
          <a
            href="/trust"
            className="shrink-0 font-medium text-[var(--accent-primary)] no-underline hover:underline"
          >
            {lang === "vi" ? "Trạng thái & Bảo mật" : "Trust & Status"}
          </a>
        </div>
      </aside>

      <div className="auth-action-panel">
        <div className="hidden lg:flex items-center justify-end gap-2 px-8 pt-6 opacity-85 hover:opacity-100 transition-opacity">
          <button
            type="button"
            data-testid="kc-theme-switcher"
            onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
            aria-label={theme === "light" ? t.themeDark : t.themeLight}
            className="sso-btn-secondary h-8 px-2.5 text-xs"
          >
            {theme === "light" ? (
              <>
                <MoonIcon />
                <span>{t.themeDark}</span>
              </>
            ) : (
              <>
                <SunIcon />
                <span>{t.themeLight}</span>
              </>
            )}
          </button>

          <nav
            aria-label="Language switcher"
            className="inline-flex items-center gap-0.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-0.5 text-xs"
          >
            {supportedLocales.map((loc) => {
              const active = loc.languageTag.toLowerCase().startsWith(lang);
              return (
                <a
                  key={loc.languageTag}
                  href={loc.url}
                  aria-current={active ? "true" : undefined}
                  className={
                    active
                      ? "px-2.5 py-1 rounded-md bg-[var(--surface-card)] text-[var(--text-primary)] font-medium no-underline shadow-xs"
                      : "px-2.5 py-1 rounded-md text-[var(--text-secondary)] hover:text-[var(--text-primary)] no-underline transition-colors"
                  }
                >
                  {loc.label}
                </a>
              );
            })}
          </nav>
        </div>

        <main className="flex flex-1 items-start justify-center px-4 pt-6 pb-8 sm:items-center sm:px-10 sm:py-10">
          <div className="sso-enter auth-focal-card w-full max-w-[464px] p-6 sm:p-10">
            <div className="mb-6 sm:mb-7">
              <h1 className="m-0 text-[clamp(1.625rem,1.25rem+1.6vw,2.25rem)] font-semibold leading-[1.15] tracking-[-0.03em] text-[var(--text-primary)]">
                {title}
              </h1>
              {subtitle && (
                <p className="mt-3 mb-0 text-[0.9375rem] leading-relaxed text-[var(--text-secondary)]">
                  {subtitle}
                </p>
              )}
            </div>

            {!hideGlobalAlert && message && localizedSummary && (
              <div
                role="alert"
                className={
                  message.type === "error"
                    ? "mb-6 sso-alert-error"
                    : message.type === "warning"
                    ? "mb-6 sso-alert-warning"
                    : "mb-6 sso-alert-info"
                }
              >
                {localizedSummary}
              </div>
            )}

            {children}
          </div>
        </main>
      </div>
    </div>
  );
}
