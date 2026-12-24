import { useEffect, type ReactNode } from "react";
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
      width="18"
      height="18"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.85"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M12 3 5 6v6c0 4.5 3 7.5 7 9 4-1.5 7-4.5 7-9V6l-7-3Z" />
      <path d="m9.5 12 1.8 1.8 3.7-3.8" />
    </svg>
  );
}

function CheckMark() {
  return (
    <svg
      width="14"
      height="14"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className="mt-0.5 shrink-0 text-[#27512B]"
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

  useEffect(() => {
    if (typeof document !== "undefined") {
      document.documentElement.lang = lang;
    }
  }, [lang]);

  const realmLabel = kcContext.realm?.displayName || kcContext.realm?.name || "Enterprise SSO";
  const realmSlug = kcContext.realm?.name || "sso";
  const message = kcContext.message;
  const localizedSummary = message?.summary
    ? localizeKeycloakMessage(String(message.summary), lang)
    : "";

  return (
    <div className="min-h-screen bg-[#F7F6F3] text-[#2F3437] flex flex-col justify-between px-4 py-6 sm:px-6 lg:py-12">
      <div className="w-full max-w-[900px] mx-auto flex-1 flex flex-col justify-center">
        <div className="sso-enter grid grid-cols-1 lg:grid-cols-[minmax(0,330px)_minmax(0,1fr)] rounded-[10px] border border-[#EAEAEA] bg-[#FFFFFF] overflow-hidden">
          {/* Left Editorial Security Rail */}
          <aside className="flex flex-col justify-between gap-6 border-b border-[#EAEAEA] lg:border-b-0 lg:border-r bg-[#FBFBFA] p-6 sm:p-8">
            <div className="space-y-6">
              <div className="flex items-center justify-between gap-3">
                <div className="flex items-center gap-3 min-w-0">
                  <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-md border border-[#EAEAEA] bg-[#FFFFFF] text-[#111111]">
                    <ShieldMark />
                  </div>
                  <div className="min-w-0">
                    <div className="truncate text-sm font-semibold text-[#111111] leading-tight">
                      Enterprise SSO
                    </div>
                    <div className="truncate text-xs text-[#5F5E5B] mt-0.5">{t.brandSubtitle}</div>
                  </div>
                </div>

                {/* Mobile language switcher */}
                <nav
                  aria-label="Language switcher mobile"
                  className="flex lg:hidden items-center gap-0.5 rounded-md border border-[#EAEAEA] bg-[#FFFFFF] p-0.5 text-[11px] shrink-0"
                >
                  {supportedLocales.map((loc) => {
                    const active = loc.languageTag.toLowerCase().startsWith(lang);
                    return (
                      <a
                        key={`mobile-${loc.languageTag}`}
                        href={loc.url}
                        aria-current={active ? "true" : undefined}
                        className={
                          active
                            ? "px-2 py-1 rounded bg-[#111111] text-[#FFFFFF] font-semibold no-underline"
                            : "px-2 py-1 rounded text-[#5F5E5B] hover:text-[#111111] no-underline"
                        }
                      >
                        {loc.languageTag.toUpperCase()}
                      </a>
                    );
                  })}
                </nav>
              </div>

              <div className="border-y border-[#EAEAEA] py-3.5">
                <div className="text-[11px] font-medium text-[#5F5E5B]">{t.realmLabel}</div>
                <div className="mt-1 flex items-center justify-between gap-2">
                  <span className="truncate text-sm font-semibold text-[#111111]">{realmLabel}</span>
                  <span className="shrink-0 rounded-full border border-[#C2E2F7] bg-[#E1F3FE] px-2.5 py-0.5 font-mono text-[11px] font-semibold text-[#185882]">
                    {realmSlug}
                  </span>
                </div>
              </div>

              <div className="hidden lg:block space-y-3 pt-1">
                <div className="text-xs font-semibold text-[#111111]">{t.securityPostureTitle}</div>
                <ul className="space-y-2.5 text-xs leading-relaxed text-[#5F5E5B] list-none m-0 p-0">
                  <li className="flex items-start gap-2.5">
                    <CheckMark />
                    <span>{t.postureOidc}</span>
                  </li>
                  <li className="flex items-start gap-2.5">
                    <CheckMark />
                    <span>{t.postureMfa}</span>
                  </li>
                  <li className="flex items-start gap-2.5">
                    <CheckMark />
                    <span>{t.postureZeroTrust}</span>
                  </li>
                </ul>
              </div>
            </div>

            <div className="hidden lg:flex items-center justify-between border-t border-[#EAEAEA] pt-4 text-[11px] text-[#5F5E5B]">
              <span className="font-mono">TLS 1.3 · PKCE S256</span>
              <span className="rounded-full border border-[#D2E3CF] bg-[#EDF3EC] px-2 py-0.5 font-medium text-[#27512B]">
                Zero-Trust
              </span>
            </div>
          </aside>

          {/* Right Auth Surface */}
          <main className="flex flex-col justify-between bg-[#FFFFFF] p-6 sm:p-8 lg:p-10">
            <div>
              <div className="hidden lg:flex justify-end mb-6">
                <nav
                  aria-label="Language switcher"
                  className="inline-flex items-center gap-0.5 rounded-md border border-[#EAEAEA] bg-[#F7F6F3] p-0.5 text-xs"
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
                            ? "px-2.5 py-1 rounded bg-[#111111] text-[#FFFFFF] font-medium no-underline"
                            : "px-2.5 py-1 rounded text-[#5F5E5B] hover:text-[#111111] hover:bg-[#EAE9E4] no-underline transition-colors"
                        }
                      >
                        {loc.label}
                      </a>
                    );
                  })}
                </nav>
              </div>

              <div className="mb-6">
                <h1 className="font-editorial text-2xl font-semibold text-[#111111] m-0">
                  {title}
                </h1>
                {subtitle && (
                  <p className="mt-2 text-sm leading-relaxed text-[#5F5E5B] m-0">{subtitle}</p>
                )}
              </div>

              {!hideGlobalAlert && message && localizedSummary && (
                <div
                  role="alert"
                  className={
                    message.type === "error"
                      ? "mb-5 rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
                      : message.type === "warning"
                      ? "mb-5 rounded-md border border-[#EFE0B2] bg-[#FBF3DB] px-4 py-3 text-sm text-[#7A5100]"
                      : "mb-5 rounded-md border border-[#C2E2F7] bg-[#E1F3FE] px-4 py-3 text-sm text-[#185882]"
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

      <footer className="w-full max-w-[900px] mx-auto mt-6 text-center text-xs text-[#5F5E5B]">
        {t.footerNotice}
      </footer>
    </div>
  );
}
