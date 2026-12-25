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

        <div className="auth-brand-content flex items-center gap-3">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center">
            {!logoFailed ? (
              <img
                src={qtsLogo}
                alt="QTS"
                className="h-9 w-9 object-contain"
                onError={() => setLogoFailed(true)}
              />
            ) : (
              <span className="flex h-9 w-9 items-center justify-center rounded-lg bg-[#1d4ed8] text-sm font-semibold text-white">
                Q
              </span>
            )}
          </div>
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold leading-tight tracking-tight text-[var(--text-primary)]">
              {t.brandName}
            </div>
            <div className="truncate text-xs text-[var(--text-secondary)]">{realmLabel}</div>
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
          <ul className="mt-7 mb-0 list-none space-y-3 p-0">
            {t.brandHighlights.map((item) => (
              <li
                key={item}
                className="flex items-start gap-2.5 text-[0.8125rem] leading-snug text-[var(--text-secondary)]"
              >
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                  className="mt-0.5 shrink-0 text-[var(--accent-primary)] opacity-80"
                >
                  <path d="M20 6 9 17l-5-5" />
                </svg>
                <span>{item}</span>
              </li>
            ))}
          </ul>
        </div>

        <div className="auth-brand-content hidden lg:block text-xs text-[var(--text-secondary)]">
          {t.footerNotice}
        </div>
      </aside>

      <div className="auth-action-panel">
        <div className="flex items-center justify-end gap-2 px-5 pt-5 sm:px-8 sm:pt-6 opacity-80 hover:opacity-100 transition-opacity">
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
                <span className="hidden sm:inline">{t.themeDark}</span>
              </>
            ) : (
              <>
                <SunIcon />
                <span className="hidden sm:inline">{t.themeLight}</span>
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

        <main className="flex flex-1 items-center justify-center px-5 py-10 sm:px-10">
          <div className="sso-enter auth-focal-card w-full max-w-[464px] p-8 sm:p-10">
            <div className="mb-7">
              <h1 className="m-0 text-[2rem] sm:text-[2.25rem] font-semibold leading-[1.12] tracking-[-0.03em] text-[var(--text-primary)]">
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
