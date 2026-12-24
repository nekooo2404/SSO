import { Template } from "../Template";
import { getMessages } from "../i18n";

export function ErrorPage({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);

  return (
    <Template kcContext={kcContext} title={t.errorTitle} hideGlobalAlert>
      <div
        role="alert"
        className="mb-5 rounded-lg border border-rose-500/35 bg-rose-500/12 px-4 py-3.5 text-sm text-rose-200 space-y-2"
      >
        <p className="m-0 font-medium">{t.errorDefaultBody}</p>
        <p className="m-0 text-xs text-rose-300/90">{t.errorSupportHint}</p>
      </div>

      {!kcContext.skipLink && kcContext.client?.baseUrl && (
        <a
          id="backToApplication"
          href={kcContext.client.baseUrl}
          className="sso-btn-primary no-underline"
        >
          {t.backToLogin}
        </a>
      )}
    </Template>
  );
}
