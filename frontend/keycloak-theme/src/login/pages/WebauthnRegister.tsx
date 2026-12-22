import { useRef, useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

function base64UrlToBytes(input: string): Uint8Array<ArrayBuffer> {
  const padded = input.replace(/-/g, "+").replace(/_/g, "/");
  const pad = padded.length % 4 === 0 ? "" : "=".repeat(4 - (padded.length % 4));
  const binary = atob(padded + pad);
  const buffer = new ArrayBuffer(binary.length);
  const bytes = new Uint8Array(buffer);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

export function buildWebauthnCreationOptions(kcContext: any): PublicKeyCredentialCreationOptions {
  const rawAlgs: Array<string | number> =
    Array.isArray(kcContext.signatureAlgorithms) && kcContext.signatureAlgorithms.length > 0
      ? kcContext.signatureAlgorithms
      : [-7, -257];

  const pubKeyCredParams: PublicKeyCredentialParameters[] = rawAlgs
    .map((a) => Number(a))
    .filter((n) => !Number.isNaN(n))
    .map((alg) => ({ type: "public-key" as const, alg }));

  const excludeRaw: string[] =
    typeof kcContext.excludeCredentialIds === "string" && kcContext.excludeCredentialIds.trim() !== ""
      ? kcContext.excludeCredentialIds.split(",").map((s: string) => s.trim()).filter(Boolean)
      : [];

  const excludeCredentials: PublicKeyCredentialDescriptor[] = excludeRaw.map((id) => ({
    id: base64UrlToBytes(id),
    type: "public-key" as const
  }));

  const authenticatorSelection: AuthenticatorSelectionCriteria = {};
  if (
    kcContext.authenticatorAttachment &&
    kcContext.authenticatorAttachment !== "not specified"
  ) {
    authenticatorSelection.authenticatorAttachment = kcContext.authenticatorAttachment;
  }
  if (
    kcContext.userVerificationRequirement &&
    kcContext.userVerificationRequirement !== "not specified"
  ) {
    authenticatorSelection.userVerification = kcContext.userVerificationRequirement;
  }
  if (kcContext.requireResidentKey === "Yes") {
    authenticatorSelection.requireResidentKey = true;
    authenticatorSelection.residentKey = "required";
  }

  return {
    challenge: base64UrlToBytes(kcContext.challenge),
    rp: { name: kcContext.rpEntityName, id: kcContext.rpId || undefined },
    user: {
      id: base64UrlToBytes(kcContext.userid),
      name: kcContext.username,
      displayName: kcContext.username
    },
    pubKeyCredParams,
    excludeCredentials,
    authenticatorSelection,
    attestation: kcContext.attestationConveyancePreference || "none"
  };
}

export function WebauthnRegister({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const formRef = useRef<HTMLFormElement>(null);
  const [label, setLabel] = useState("");

  const handleRegister = async () => {
    try {
      const publicKey = buildWebauthnCreationOptions(kcContext);
      const cred = (await navigator.credentials.create({ publicKey })) as PublicKeyCredential | null;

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
      const transports = typeof resp.getTransports === "function" ? resp.getTransports().join(",") : "";
      (formRef.current.elements.namedItem("transports") as HTMLInputElement).value = transports;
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
