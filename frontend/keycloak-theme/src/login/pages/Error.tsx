import { Template } from "../Template";
import { getMessages } from "../i18n";

export function ErrorPage({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);

  return (
    <Template kcContext={kcContext} title={t.errorTitle} hideGlobalAlert>
      <div
        role="alert"
        className="mb-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-800 space-y-2"
      >
        <p className="m-0 font-medium">{t.errorDefaultBody}</p>
        <p className="m-0 text-xs text-red-700">{t.errorSupportHint}</p>
      </div>

      {!kcContext.skipLink && kcContext.client?.baseUrl && (
        <a
          id="backToApplication"
          href={kcContext.client.baseUrl}
          className="inline-block w-full text-center rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white hover:bg-[#0a3860] no-underline"
        >
          {t.backToLogin}
        </a>
      )}
    </Template>
  );
}
