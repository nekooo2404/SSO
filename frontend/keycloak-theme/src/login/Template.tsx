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

  const supportedLocales: Array<{ languageTag: string; label: string; url: string }> =
    kcContext.locale?.supported ?? [
      { languageTag: "vi", label: "Tiếng Việt", url: "?kc_locale=vi" },
      { languageTag: "en", label: "English", url: "?kc_locale=en" }
    ];

  useEffect(() => {
    if (typeof document !== "undefined") {
      document.documentElement.lang = lang;
      document.documentElement.dataset.theme = theme;
    }
  }, [lang, theme]);

  const rawRealmName = String(kcContext.realm?.name ?? "").toLowerCase();
  const realmLabel =
    rawRealmName === "platform" || !kcContext.realm?.displayName
      ? rawRealmName === "platform"
        ? t.platformWorkspaceLabel
        : kcContext.realm?.displayName || kcContext.realm?.name || t.brandName
      : kcContext.realm.displayName;

  const message = kcContext.message;
  const localizedSummary = message?.summary
    ? localizeKeycloakMessage(String(message.summary), lang)
    : "";

  return (
    <div className="min-h-screen bg-[var(--surface-canvas)] text-[var(--text-body)] flex flex-col justify-center px-4 py-8 sm:px-6">
      <div className="w-full max-w-[440px] mx-auto">
        {/* Top bar: Official QTS Brand + Theme + Language switcher */}
        <div className="mb-5 flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center">
              {!logoFailed ? (
                <img
                  src={qtsLogo}
                  alt="QTS"
                  className="h-9 w-9 object-contain"
                  onError={() => setLogoFailed(true)}
                />
              ) : (
                <span className="flex h-9 w-9 items-center justify-center rounded-lg bg-[#091423] text-sm font-semibold text-[#618DC9]">
                  Q
                </span>
              )}
            </div>
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold text-[var(--text-primary)] leading-tight">
                {t.brandName}
              </div>
              <div className="truncate text-xs text-[var(--text-secondary)]">{realmLabel}</div>
            </div>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              data-testid="kc-theme-switcher"
              onClick={() => setTheme((prev) => (prev === "light" ? "dark" : "light"))}
              aria-label={theme === "light" ? t.themeDark : t.themeLight}
              title={theme === "light" ? t.themeDark : t.themeLight}
              className="inline-flex h-7 w-7 items-center justify-center rounded-md border border-[var(--border-subtle)] bg-[var(--surface-card)] text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--surface-hover)] cursor-pointer transition-colors"
            >
              {theme === "light" ? <MoonIcon /> : <SunIcon />}
            </button>

            <nav
              aria-label="Language switcher"
              className="inline-flex items-center gap-0.5 rounded-md border border-[var(--border-subtle)] bg-[var(--surface-card)] p-0.5 text-xs"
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
                        ? "px-2 py-1 rounded bg-[var(--accent-primary)] text-white font-medium no-underline"
                        : "px-2 py-1 rounded text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:bg-[var(--surface-hover)] no-underline transition-colors"
                    }
                  >
                    {loc.label}
                  </a>
                );
              })}
            </nav>
          </div>
        </div>

        {/* Focused single-column auth card */}
        <main className="sso-enter sso-card p-6 sm:p-8">
          <div className="mb-6 border-b border-[var(--border-subtle)] pb-4">
            <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)] m-0">
              {title}
            </h1>
            {subtitle && (
              <p className="mt-1.5 text-sm leading-relaxed text-[var(--text-secondary)] m-0">
                {subtitle}
              </p>
            )}
          </div>

          {!hideGlobalAlert && message && localizedSummary && (
            <div
              role="alert"
              className={
                message.type === "error"
                  ? "mb-5 sso-alert-error"
                  : message.type === "warning"
                  ? "mb-5 sso-alert-warning"
                  : "mb-5 sso-alert-info"
              }
            >
              {localizedSummary}
            </div>
          )}

          {children}
        </main>

        <p className="mt-5 text-center text-xs text-[var(--text-muted)] m-0">
          {t.footerNotice}
        </p>
      </div>
    </div>
  );
}
