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
    <div className="min-h-screen bg-[#F7F6F3] text-[#2F3437] flex flex-col justify-center px-4 py-8 sm:px-6">
      <div className="w-full max-w-[460px] mx-auto">
        {/* Top bar: Brand + Language switcher */}
        <div className="mb-5 flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-md border border-[#EAEAEA] bg-[#FFFFFF] text-[#111111]">
              <ShieldMark />
            </div>
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold text-[#111111] leading-tight">
                Enterprise SSO
              </div>
              <div className="truncate text-xs text-[#5F5E5B]">{realmLabel}</div>
            </div>
          </div>

          <nav
            aria-label="Language switcher"
            className="inline-flex shrink-0 items-center gap-0.5 rounded-md border border-[#EAEAEA] bg-[#FFFFFF] p-0.5 text-xs"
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
                      : "px-2.5 py-1 rounded text-[#5F5E5B] hover:text-[#111111] hover:bg-[#F2F1ED] no-underline transition-colors"
                  }
                >
                  {loc.label}
                </a>
              );
            })}
          </nav>
        </div>

        {/* Focused single-column auth card */}
        <main className="sso-enter rounded-[10px] border border-[#EAEAEA] bg-[#FFFFFF] p-6 sm:p-8">
          <div className="mb-6 flex items-start justify-between gap-3 border-b border-[#EAEAEA] pb-5">
            <div className="min-w-0">
              <h1 className="font-editorial text-2xl font-semibold text-[#111111] m-0">
                {title}
              </h1>
              {subtitle && (
                <p className="mt-1.5 text-sm leading-relaxed text-[#5F5E5B] m-0">{subtitle}</p>
              )}
            </div>
            <span
              title={t.realmLabel}
              className="mt-1 shrink-0 rounded-full border border-[#C2E2F7] bg-[#E1F3FE] px-2.5 py-0.5 font-mono text-[11px] font-medium text-[#185882]"
            >
              {realmSlug}
            </span>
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
        </main>
      </div>
    </div>
  );
}
