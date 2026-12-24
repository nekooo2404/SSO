import { useRef } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function WebauthnAuthenticate({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const formRef = useRef<HTMLFormElement>(null);

  const handleAuthenticate = async () => {
    try {
      const challengeBytes = Uint8Array.from(
        atob(kcContext.challenge.replace(/-/g, "+").replace(/_/g, "/")),
        (c) => c.charCodeAt(0)
      );
      const allowCredentials = (kcContext.authenticators?.authenticators ?? []).map((a: any) => ({
        id: Uint8Array.from(atob(a.credentialId.replace(/-/g, "+").replace(/_/g, "/")), (c) =>
          c.charCodeAt(0)
        ),
        type: "public-key" as const
      }));

      const assertion = (await navigator.credentials.get({
        publicKey: {
          challenge: challengeBytes,
          rpId: kcContext.rpId,
          allowCredentials,
          userVerification: kcContext.userVerification || "preferred"
        }
      })) as PublicKeyCredential | null;

      if (!assertion || !formRef.current) return;
      const resp = assertion.response as AuthenticatorAssertionResponse;
      const toB64Url = (buf: ArrayBuffer) =>
        btoa(String.fromCharCode(...new Uint8Array(buf)))
          .replace(/\+/g, "-")
          .replace(/\//g, "_")
          .replace(/=+$/, "");

      (formRef.current.elements.namedItem("clientDataJSON") as HTMLInputElement).value = toB64Url(
        resp.clientDataJSON
      );
      (formRef.current.elements.namedItem("authenticatorData") as HTMLInputElement).value =
        toB64Url(resp.authenticatorData);
      (formRef.current.elements.namedItem("signature") as HTMLInputElement).value = toB64Url(
        resp.signature
      );
      (formRef.current.elements.namedItem("credentialId") as HTMLInputElement).value = assertion.id;
      if (resp.userHandle) {
        (formRef.current.elements.namedItem("userHandle") as HTMLInputElement).value = toB64Url(
          resp.userHandle
        );
      }
      formRef.current.submit();
    } catch (err: any) {
      if (formRef.current) {
        (formRef.current.elements.namedItem("error") as HTMLInputElement).value =
          err?.message || "WebAuthn authentication failed";
        formRef.current.submit();
      }
    }
  };

  return (
    <Template kcContext={kcContext} title={t.webauthnAuthTitle} subtitle={t.webauthnAuthSubtitle}>
      <form
        id="webauth"
        ref={formRef}
        action={kcContext.url.loginAction}
        method="post"
        className="space-y-4"
      >
        <input type="hidden" id="clientDataJSON" name="clientDataJSON" />
        <input type="hidden" id="authenticatorData" name="authenticatorData" />
        <input type="hidden" id="signature" name="signature" />
        <input type="hidden" id="credentialId" name="credentialId" />
        <input type="hidden" id="userHandle" name="userHandle" />
        <input type="hidden" id="error" name="error" />

        <button
          id="authenticateWebAuthnButton"
          type="button"
          onClick={handleAuthenticate}
          className="sso-btn-primary"
        >
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.75"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <circle cx="7.5" cy="15.5" r="5.5" />
            <path d="m21 2-9.6 9.6" />
            <path d="m15.5 7.5 3 3L22 7l-3-3" />
          </svg>
          {t.webauthnAuthButton}
        </button>
      </form>

      {kcContext.auth?.showTryAnotherWayLink && (
        <form
          id="kc-select-try-another-way-form"
          action={kcContext.url.loginAction}
          method="post"
          className="mt-5 border-t border-[#1e2b42] pt-4 text-center"
        >
          <input type="hidden" name="tryAnotherWay" value="on" />
          <button
            id="try-another-way"
            type="submit"
            className="text-sm font-medium text-[#60a5fa] hover:text-[#93c5fd] hover:underline bg-transparent border-0 cursor-pointer"
          >
            {t.tryAnotherWay}
          </button>
        </form>
      )}
    </Template>
  );
}
