import { Suspense, lazy } from "react";
import { useI18n } from "./kcI18n";
import { Login } from "./pages/Login";
import { LoginOtp } from "./pages/LoginOtp";
import { LoginConfigTotp } from "./pages/LoginConfigTotp";
import { WebauthnAuthenticate } from "./pages/WebauthnAuthenticate";
import { WebauthnRegister } from "./pages/WebauthnRegister";
import { LoginResetPassword } from "./pages/LoginResetPassword";
import { LoginUpdatePassword } from "./pages/LoginUpdatePassword";
import { LoginPageExpired } from "./pages/LoginPageExpired";
import { ErrorPage } from "./pages/Error";

const DefaultPage = lazy(() => import("keycloakify/login/DefaultPage"));
const DefaultTemplate = lazy(() => import("keycloakify/login/Template"));
const UserProfileFormFields = lazy(() => import("keycloakify/login/UserProfileFormFields"));

function FallbackDefaultPage({ kcContext }: { kcContext: any }) {
  const { i18n } = useI18n({ kcContext });
  return (
    <Suspense fallback={<div className="p-8 text-center text-slate-500">Loading...</div>}>
      <DefaultPage
        kcContext={kcContext}
        i18n={i18n}
        classes={{}}
        Template={DefaultTemplate}
        doUseDefaultCss={true}
        UserProfileFormFields={UserProfileFormFields}
        doMakeUserConfirmPassword={true}
      />
    </Suspense>
  );
}

export function KcPage({ kcContext }: { kcContext: any }) {
  switch (kcContext.pageId) {
    case "login.ftl":
      return <Login kcContext={kcContext} />;
    case "login-otp.ftl":
      return <LoginOtp kcContext={kcContext} />;
    case "login-config-totp.ftl":
      return <LoginConfigTotp kcContext={kcContext} />;
    case "webauthn-authenticate.ftl":
      return <WebauthnAuthenticate kcContext={kcContext} />;
    case "webauthn-register.ftl":
      return <WebauthnRegister kcContext={kcContext} />;
    case "login-reset-password.ftl":
      return <LoginResetPassword kcContext={kcContext} />;
    case "login-update-password.ftl":
      return <LoginUpdatePassword kcContext={kcContext} />;
    case "login-page-expired.ftl":
      return <LoginPageExpired kcContext={kcContext} />;
    case "error.ftl":
      return <ErrorPage kcContext={kcContext} />;
    default:
      return <FallbackDefaultPage kcContext={kcContext} />;
  }
}

export default KcPage;
