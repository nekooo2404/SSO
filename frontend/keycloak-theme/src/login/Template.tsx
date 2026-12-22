import type { ReactNode } from "react";
import { getMessages, resolveLang } from "./i18n";

interface TemplateProps {
  kcContext: any;
  title: string;
  subtitle?: string;
  children: ReactNode;
  hideGlobalAlert?: boolean;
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
  const message = kcContext.message;

  return (
    <div className="min-h-screen flex flex-col justify-between bg-slate-50 px-4 py-8">
      <header className="w-full max-w-md mx-auto flex items-center justify-between mb-6">
        <div className="flex items-center gap-3">
          <div
            className="w-10 h-10 rounded-lg bg-[#0f4c81] text-white font-bold flex items-center justify-center shadow-sm"
            aria-hidden="true"
          >
            SSO
          </div>
          <div>
            <div className="text-base font-semibold text-slate-900 leading-tight">{realmLabel}</div>
            <div className="text-xs text-slate-500">{t.brandSubtitle}</div>
          </div>
        </div>

        <nav aria-label="Language switcher" className="flex items-center gap-1 bg-white border border-slate-200 rounded-md p-1 text-xs">
          {supportedLocales.map((loc) => {
            const active = loc.languageTag.toLowerCase().startsWith(lang);
            return (
              <a
                key={loc.languageTag}
                href={loc.url}
                className={
                  active
                    ? "px-2 py-1 rounded bg-[#0f4c81] text-white font-medium no-underline"
                    : "px-2 py-1 rounded text-slate-600 hover:bg-slate-100 no-underline"
                }
              >
                {loc.label}
              </a>
            );
          })}
        </nav>
      </header>

      <main className="w-full max-w-md mx-auto bg-white border border-slate-200 rounded-xl shadow-sm p-7">
        <h1 className="text-xl font-semibold text-slate-900 mb-1">{title}</h1>
        {subtitle && <p className="text-sm text-slate-600 mb-5">{subtitle}</p>}

        {!hideGlobalAlert && message && (
          <div
            role="alert"
            className={
              message.type === "error"
                ? "mb-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800"
                : message.type === "warning"
                ? "mb-4 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-900"
                : "mb-4 rounded-lg border border-sky-200 bg-sky-50 px-4 py-3 text-sm text-sky-900"
            }
          >
            {message.summary}
          </div>
        )}

        {children}
      </main>

      <footer className="w-full max-w-md mx-auto mt-6 text-center text-xs text-slate-500">
        {t.footerNotice}
      </footer>
    </div>
  );
}
