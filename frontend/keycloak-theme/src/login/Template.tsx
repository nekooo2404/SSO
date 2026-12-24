import type { ReactNode } from "react";
import { getMessages, localizeKeycloakMessage, resolveLang } from "./i18n";

interface TemplateProps {
  kcContext: any;
  title: string;
  subtitle?: string;
  children: ReactNode;
  hideGlobalAlert?: boolean;
}

function ShieldMark() {
  return (
    <svg
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.75"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
      <path d="m9 12 2 2 4-4" />
    </svg>
  );
}

function CheckDot() {
  return (
    <svg
      width="15"
      height="15"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className="mt-0.5 shrink-0 text-[#60a5fa]"
      aria-hidden="true"
    >
      <polyline points="20 6 9 17 4 12" />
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
  const supportedLocales: Array<{ languageTag: string; label: string; url: string }> =
    kcContext.locale?.supported ?? [
      { languageTag: "vi", label: "Tiếng Việt", url: "?kc_locale=vi" },
      { languageTag: "en", label: "English", url: "?kc_locale=en" }
    ];

  const realmLabel = kcContext.realm?.displayName || kcContext.realm?.name || "Enterprise SSO";
  const realmSlug = kcContext.realm?.name || "sso";
  const message = kcContext.message;
  const localizedSummary = message?.summary
    ? localizeKeycloakMessage(String(message.summary), lang)
    : "";

  return (
    <div className="min-h-screen bg-[#090d16] text-[#eef2f8] flex flex-col justify-between px-4 py-6 sm:px-6 lg:py-10">
      <div className="w-full max-w-[920px] mx-auto flex-1 flex flex-col justify-center">
        <div className="grid grid-cols-1 lg:grid-cols-[minmax(0,340px)_minmax(0,1fr)] rounded-2xl border border-[#1e2b42] bg-[#0e1420] overflow-hidden shadow-[0_24px_60px_-24px_rgba(0,0,0,0.75)]">
          {/* Left Security Posture Rail */}
          <aside className="flex flex-col justify-between gap-6 border-b border-[#1e2b42] lg:border-b-0 lg:border-r bg-[#0b101b] p-6 sm:p-7">
            <div className="space-y-6">
              <div className="flex items-center justify-between gap-3">
                <div className="flex items-center gap-3 min-w-0">
                  <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg border border-[#2d4061] bg-[#131b2b] text-[#60a5fa]">
                    <ShieldMark />
                  </div>
                  <div className="min-w-0">
                    <div className="truncate text-sm font-semibold text-[#eef2f8] leading-tight">
                      Enterprise SSO
                    </div>
                    <div className="truncate text-xs text-[#9fb0c9] mt-0.5">{t.brandSubtitle}</div>
                  </div>
                </div>

                {/* Mobile language switcher */}
                <nav
                  aria-label="Language switcher mobile"
                  className="flex lg:hidden items-center gap-0.5 rounded-lg border border-[#1e2b42] bg-[#131b2b] p-0.5 text-[11px] shrink-0"
                >
                  {supportedLocales.map((loc) => {
                    const active = loc.languageTag.toLowerCase().startsWith(lang);
                    return (
                      <a
                        key={`mobile-${loc.languageTag}`}
                        href={loc.url}
                        className={
                          active
                            ? "px-2 py-1 rounded-md bg-[#2563eb] text-white font-semibold no-underline"
                            : "px-2 py-1 rounded-md text-[#9fb0c9] hover:text-[#eef2f8] no-underline"
                        }
                      >
                        {loc.languageTag.toUpperCase()}
                      </a>
                    );
                  })}
                </nav>
              </div>

              <div className="border-y border-[#1e2b42] py-3.5">
                <div className="text-[11px] font-medium text-[#7f93b0]">{t.realmLabel}</div>
                <div className="mt-1 flex items-center justify-between gap-2">
                  <span className="truncate text-sm font-semibold text-[#eef2f8]">{realmLabel}</span>
                  <span className="shrink-0 rounded border border-[#2d4061] bg-[#131b2b] px-2 py-0.5 font-mono text-[11px] text-[#60a5fa]">
                    {realmSlug}
                  </span>
                </div>
              </div>

              <div className="hidden lg:block space-y-3 pt-1">
                <div className="text-xs font-semibold text-[#9fb0c9]">{t.securityPostureTitle}</div>
                <ul className="space-y-2.5 text-xs leading-relaxed text-[#9fb0c9] list-none m-0 p-0">
                  <li className="flex items-start gap-2.5">
                    <CheckDot />
                    <span>{t.postureOidc}</span>
                  </li>
                  <li className="flex items-start gap-2.5">
                    <CheckDot />
                    <span>{t.postureMfa}</span>
                  </li>
                  <li className="flex items-start gap-2.5">
                    <CheckDot />
                    <span>{t.postureZeroTrust}</span>
                  </li>
                </ul>
              </div>
            </div>

            <div className="hidden lg:flex items-center justify-between border-t border-[#1e2b42] pt-4 text-[11px] text-[#7f93b0]">
              <span className="font-mono">TLS 1.3 · PKCE S256</span>
              <span className="inline-flex items-center gap-1.5 text-emerald-400">
                <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" aria-hidden="true" />
                Zero-Trust
              </span>
            </div>
          </aside>

          {/* Right Auth Surface */}
          <main className="flex flex-col justify-between bg-[#131b2b] p-6 sm:p-8 lg:p-9">
            <div>
              <div className="hidden lg:flex justify-end mb-6">
                <nav
                  aria-label="Language switcher"
                  className="inline-flex items-center gap-0.5 rounded-lg border border-[#1e2b42] bg-[#0b101b] p-1 text-xs"
                >
                  {supportedLocales.map((loc) => {
                    const active = loc.languageTag.toLowerCase().startsWith(lang);
                    return (
                      <a
                        key={loc.languageTag}
                        href={loc.url}
                        className={
                          active
                            ? "px-2.5 py-1 rounded-md bg-[#2563eb] text-white font-semibold no-underline"
                            : "px-2.5 py-1 rounded-md text-[#9fb0c9] hover:text-[#eef2f8] hover:bg-[#192438] no-underline transition-colors"
                        }
                      >
                        {loc.label}
                      </a>
                    );
                  })}
                </nav>
              </div>

              <div className="mb-6">
                <h1 className="text-xl font-semibold tracking-tight text-[#eef2f8] m-0">
                  {title}
                </h1>
                {subtitle && (
                  <p className="mt-1.5 text-sm leading-relaxed text-[#9fb0c9] m-0">{subtitle}</p>
                )}
              </div>

              {!hideGlobalAlert && message && localizedSummary && (
                <div
                  role="alert"
                  className={
                    message.type === "error"
                      ? "mb-5 rounded-lg border border-rose-500/35 bg-rose-500/12 px-4 py-3 text-sm text-rose-200"
                      : message.type === "warning"
                      ? "mb-5 rounded-lg border border-amber-500/35 bg-amber-500/12 px-4 py-3 text-sm text-amber-200"
                      : "mb-5 rounded-lg border border-sky-500/35 bg-sky-500/12 px-4 py-3 text-sm text-sky-200"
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

      <footer className="w-full max-w-[920px] mx-auto mt-6 text-center text-xs text-[#7f93b0]">
        {t.footerNotice}
      </footer>
    </div>
  );
}
