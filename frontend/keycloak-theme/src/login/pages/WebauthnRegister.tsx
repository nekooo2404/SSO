import { useRef, useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

export function WebauthnRegister({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const formRef = useRef<HTMLFormElement>(null);
  const [label, setLabel] = useState("");

  const handleRegister = async () => {
    try {
      const challengeBytes = Uint8Array.from(
        atob(kcContext.challenge.replace(/-/g, "+").replace(/_/g, "/")),
        (c) => c.charCodeAt(0)
      );
      const userIdBytes = Uint8Array.from(
        atob(kcContext.userid.replace(/-/g, "+").replace(/_/g, "/")),
        (c) => c.charCodeAt(0)
      );

      const cred = (await navigator.credentials.create({
        publicKey: {
          challenge: challengeBytes,
          rp: { name: kcContext.rpEntityName, id: kcContext.rpId || undefined },
          user: {
            id: userIdBytes,
            name: kcContext.username,
            displayName: kcContext.username
          },
          pubKeyCredParams: [
            { type: "public-key", alg: -7 },
            { type: "public-key", alg: -257 }
          ],
          attestation: kcContext.attestationConveyancePreference || "none"
        }
      })) as PublicKeyCredential | null;

      if (!cred || !formRef.current) return;
      const resp = cred.response as AuthenticatorAttestationResponse;
      const toB64Url = (buf: ArrayBuffer) =>
        btoa(String.fromCharCode(...new Uint8Array(buf)))
          .replace(/\+/g, "-")
          .replace(/\//g, "_")
          .replace(/=+$/, "");

      (formRef.current.elements.namedItem("clientDataJSON") as HTMLInputElement).value = toB64Url(
        resp.clientDataJSON
      );
      (formRef.current.elements.namedItem("attestationObject") as HTMLInputElement).value =
        toB64Url(resp.attestationObject);
      (formRef.current.elements.namedItem("publicKeyCredentialId") as HTMLInputElement).value =
        cred.id;
      (formRef.current.elements.namedItem("authenticatorLabel") as HTMLInputElement).value =
        label || "Passkey";
      formRef.current.submit();
    } catch (err: any) {
      if (formRef.current) {
        (formRef.current.elements.namedItem("error") as HTMLInputElement).value =
          err?.message || "WebAuthn registration failed";
        formRef.current.submit();
      }
    }
  };

  return (
    <Template kcContext={kcContext} title={t.webauthnRegTitle} subtitle={t.webauthnRegSubtitle}>
      <form
        id="register"
        ref={formRef}
        action={kcContext.url.loginAction}
        method="post"
        className="space-y-4"
      >
        <input type="hidden" id="clientDataJSON" name="clientDataJSON" />
        <input type="hidden" id="attestationObject" name="attestationObject" />
        <input type="hidden" id="publicKeyCredentialId" name="publicKeyCredentialId" />
        <input type="hidden" id="authenticatorLabel" name="authenticatorLabel" />
        <input type="hidden" id="transports" name="transports" />
        <input type="hidden" id="error" name="error" />

        <div>
          <label htmlFor="passkey-label" className="block text-sm font-medium text-slate-700 mb-1">
            {t.totpDeviceNameLabel}
          </label>
          <input
            id="passkey-label"
            type="text"
            value={label}
            onChange={(e) => setLabel(e.target.value)}
            placeholder={t.totpDeviceNamePlaceholder}
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-[#0f4c81] focus:outline-none focus:ring-2 focus:ring-[#0f4c81]/20"
          />
        </div>

        <button
          id="registerWebAuthn"
          type="button"
          onClick={handleRegister}
          className="w-full rounded-lg bg-[#0f4c81] px-4 py-2.5 text-sm font-semibold text-white hover:bg-[#0a3860] cursor-pointer"
        >
          {t.webauthnRegButton}
        </button>
      </form>
    </Template>
  );
}
