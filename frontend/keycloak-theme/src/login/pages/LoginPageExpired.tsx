import { Template } from "../Template";
import { getMessages } from "../i18n";
import { resolveFreshSignInHref } from "./Error";

export function LoginPageExpired({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  // Always initiate a fresh OIDC authorization request instead of relying on
  // kcContext.url.loginRestartFlowUrl / loginAction which hold stale state after idle timeout.
  const freshHref = resolveFreshSignInHref(kcContext);

  return (
    <Template kcContext={kcContext} title={t.pageExpiredTitle} hideGlobalAlert>
      <div role="alert" className="mb-5 sso-alert-warning space-y-2">
        <p className="m-0 font-medium">{t.pageExpiredBody}</p>
      </div>

      <div className="space-y-3">
        <a id="loginRestartLink" href={freshHref} className="sso-btn-primary">
          {t.startNewSignIn}
        </a>

        {freshHref !== "/" && (
          <a id="backToPortalHome" href="/" className="sso-btn-secondary w-full text-sm no-underline">
            {t.backToHomeLink}
          </a>
        )}
      </div>
    </Template>
  );
}
