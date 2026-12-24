import { Template } from "../Template";
import { getMessages } from "../i18n";

export function ErrorPage({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const backHref = kcContext.url?.loginUrl || kcContext.client?.baseUrl;

  return (
    <Template kcContext={kcContext} title={t.errorTitle} hideGlobalAlert>
      <div
        role="alert"
        className="mb-5 rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3.5 text-sm text-[#8F2624] space-y-2"
      >
        <p className="m-0 font-medium">{t.errorDefaultBody}</p>
        <p className="m-0 text-xs text-[#8F2624]/90">{t.errorSupportHint}</p>
      </div>

      {!kcContext.skipLink && backHref && (
        <a
          id="backToApplication"
          href={backHref}
          className="sso-btn-primary no-underline"
        >
          {t.backToLogin}
        </a>
      )}
    </Template>
  );
}
