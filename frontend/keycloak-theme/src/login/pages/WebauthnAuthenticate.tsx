import { useRef } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function base64UrlToBytes(input: string): Uint8Array<ArrayBuffer> {
  const normalized = input.replace(/-/g, "+").replace(/_/g, "/");
  const pad = normalized.length % 4 === 0 ? "" : "=".repeat(4 - (normalized.length % 4));
  const binary = atob(normalized + pad);
  const buffer = new ArrayBuffer(binary.length);
  const bytes = new Uint8Array(buffer);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

export function WebauthnAuthenticate({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const formRef = useRef<HTMLFormElement>(null);

  const handleAuthenticate = async () => {
    try {
      const challengeBytes = base64UrlToBytes(String(kcContext.challenge ?? ""));
      const allowCredentials = (kcContext.authenticators?.authenticators ?? []).map((a: any) => ({
        id: base64UrlToBytes(String(a.credentialId ?? "")),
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
            strokeWidth="1.85"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <circle cx="8" cy="14.5" r="3.5" />
            <path d="m10.7 12 8.3-8.3M16.5 6.2l2 2M14 8.7l2 2" />
          </svg>
          {t.webauthnAuthButton}
        </button>
      </form>

      {kcContext.auth?.showTryAnotherWayLink && (
        <form
          id="kc-select-try-another-way-form"
          action={kcContext.url.loginAction}
          method="post"
          className="mt-5 border-t border-[#EAEAEA] pt-4 text-center"
        >
          <input type="hidden" name="tryAnotherWay" value="on" />
          <button
            id="try-another-way"
            type="submit"
            className="text-sm font-medium text-[#5F5E5B] hover:text-[#111111] underline underline-offset-2 bg-transparent border-0 cursor-pointer"
          >
            {t.tryAnotherWay}
          </button>
        </form>
      )}
    </Template>
  );
}
