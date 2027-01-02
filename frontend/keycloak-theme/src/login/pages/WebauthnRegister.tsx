import { useRef, useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";
import { base64UrlToBytes, bytesToBase64Url } from "./WebauthnAuthenticate";

const VALID_ATTESTATIONS = new Set<AttestationConveyancePreference>([
  "none",
  "indirect",
  "direct",
  "enterprise"
]);

const VALID_ATTACHMENTS = new Set<AuthenticatorAttachment>(["platform", "cross-platform"]);

const VALID_USER_VERIFICATIONS = new Set<UserVerificationRequirement>([
  "required",
  "preferred",
  "discouraged"
]);

export function detectDefaultPasskeyLabel(): string {
  if (typeof navigator === "undefined") {
    return "Passkey";
  }
  const ua = navigator.userAgent || "";
  if (/Macintosh|Mac OS X/i.test(ua)) {
    return "MacBook Touch ID";
  }
  if (/Windows/i.test(ua)) {
    return "Windows Hello";
  }
  if (/iPhone|iPad/i.test(ua)) {
    return "iPhone / iPad Face ID";
  }
  if (/Android/i.test(ua)) {
    return "Android Passkey";
  }
  return "Passkey";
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

  // Ensure standard macOS (ES256 = -7) and Windows Hello (RS256 = -257) algorithms are present
  if (pubKeyCredParams.length === 0) {
    pubKeyCredParams.push({ type: "public-key", alg: -7 }, { type: "public-key", alg: -257 });
  }

  const excludeRaw: string[] =
    typeof kcContext.excludeCredentialIds === "string" && kcContext.excludeCredentialIds.trim() !== ""
      ? kcContext.excludeCredentialIds
          .split(",")
          .map((s: string) => s.trim())
          .filter(Boolean)
      : [];

  const excludeCredentials: PublicKeyCredentialDescriptor[] = excludeRaw.map((id) => ({
    id: base64UrlToBytes(id),
    type: "public-key" as const
  }));

  const authenticatorSelection: AuthenticatorSelectionCriteria = {};
  const rawAttachment = String(kcContext.authenticatorAttachment ?? "").trim().toLowerCase();
  if (VALID_ATTACHMENTS.has(rawAttachment as AuthenticatorAttachment)) {
    authenticatorSelection.authenticatorAttachment = rawAttachment as AuthenticatorAttachment;
  }

  const rawUv = String(kcContext.userVerificationRequirement ?? "").trim().toLowerCase();
  authenticatorSelection.userVerification = VALID_USER_VERIFICATIONS.has(
    rawUv as UserVerificationRequirement
  )
    ? (rawUv as UserVerificationRequirement)
    : "required";

  const rawResidentKey = String(kcContext.requireResidentKey ?? "").trim();
  if (rawResidentKey === "Yes") {
    authenticatorSelection.requireResidentKey = true;
    authenticatorSelection.residentKey = "required";
  } else if (rawResidentKey === "No") {
    authenticatorSelection.requireResidentKey = false;
    authenticatorSelection.residentKey = "discouraged";
  } else {
    // Standard Passkey compatibility for Windows Hello & macOS iCloud Keychain
    authenticatorSelection.residentKey = "preferred";
  }

  const rawAttestation = String(kcContext.attestationConveyancePreference ?? "").trim().toLowerCase();
  const attestation: AttestationConveyancePreference = VALID_ATTESTATIONS.has(
    rawAttestation as AttestationConveyancePreference
  )
    ? (rawAttestation as AttestationConveyancePreference)
    : "none";

  const timeoutSec = Number(kcContext.createTimeout);
  const timeout = Number.isFinite(timeoutSec) && timeoutSec > 0 ? timeoutSec * 1000 : 120000;

  const rpId = typeof kcContext.rpId === "string" && kcContext.rpId.trim() !== ""
    ? kcContext.rpId.trim()
    : undefined;

  return {
    challenge: base64UrlToBytes(String(kcContext.challenge ?? "")),
    rp: {
      name: kcContext.rpEntityName || "QTS SSO",
      ...(rpId ? { id: rpId } : {})
    },
    user: {
      id: base64UrlToBytes(String(kcContext.userid ?? "")),
      name: String(kcContext.username ?? ""),
      displayName: String(kcContext.userDisplayName || kcContext.username || "")
    },
    pubKeyCredParams,
    excludeCredentials,
    authenticatorSelection,
    attestation,
    timeout
  };
}

export function WebauthnRegister({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const formRef = useRef<HTMLFormElement>(null);
  const [label, setLabel] = useState(() => detectDefaultPasskeyLabel());
  const [busy, setBusy] = useState(false);
  const [localError, setLocalError] = useState<string | null>(null);

  const handleRegister = async () => {
    setLocalError(null);
    if (
      typeof window === "undefined" ||
      !window.isSecureContext ||
      typeof window.PublicKeyCredential === "undefined" ||
      !navigator.credentials?.create
    ) {
      setLocalError(t.webauthnUnsupportedError);
      return;
    }

    setBusy(true);
    try {
      const publicKey = buildWebauthnCreationOptions(kcContext);
      const cred = (await navigator.credentials.create({ publicKey })) as PublicKeyCredential | null;

      if (!cred || !formRef.current) {
        setBusy(false);
        return;
      }
      const resp = cred.response as AuthenticatorAttestationResponse;

      (formRef.current.elements.namedItem("clientDataJSON") as HTMLInputElement).value =
        bytesToBase64Url(resp.clientDataJSON);
      (formRef.current.elements.namedItem("attestationObject") as HTMLInputElement).value =
        bytesToBase64Url(resp.attestationObject);
      (formRef.current.elements.namedItem("publicKeyCredentialId") as HTMLInputElement).value =
        cred.id;
      (formRef.current.elements.namedItem("authenticatorLabel") as HTMLInputElement).value =
        label.trim() || detectDefaultPasskeyLabel();
      const transports = typeof resp.getTransports === "function" ? resp.getTransports().join(",") : "";
      (formRef.current.elements.namedItem("transports") as HTMLInputElement).value = transports;
      (formRef.current.elements.namedItem("error") as HTMLInputElement).value = "";
      formRef.current.submit();
    } catch (err: any) {
      setBusy(false);
      const errName = String(err?.name ?? "");
      if (errName === "InvalidStateError") {
        setLocalError(t.webauthnAlreadyRegisteredError);
      } else if (errName === "NotAllowedError" || errName === "AbortError") {
        setLocalError(t.webauthnCancelledError);
      } else {
        setLocalError(err?.message || t.webauthnCancelledError);
      }
    }
  };

  return (
    <Template kcContext={kcContext} title={t.webauthnRegTitle} subtitle={t.webauthnRegSubtitle}>
      {localError && (
        <div role="alert" className="mb-4 sso-alert-error">
          {localError}
        </div>
      )}

      <form
        id="register"
        ref={formRef}
        action={kcContext.url.loginAction}
        method="post"
        onSubmit={(e) => {
          e.preventDefault();
          if (!busy) {
            void handleRegister();
          }
        }}
        className="space-y-4"
      >
        <input type="hidden" id="clientDataJSON" name="clientDataJSON" />
        <input type="hidden" id="attestationObject" name="attestationObject" />
        <input type="hidden" id="publicKeyCredentialId" name="publicKeyCredentialId" />
        <input type="hidden" id="authenticatorLabel" name="authenticatorLabel" />
        <input type="hidden" id="transports" name="transports" />
        <input type="hidden" id="error" name="error" />

        <div>
          <label
            htmlFor="passkey-label"
            className="block text-sm font-medium text-[var(--text-primary)] mb-1.5"
          >
            {t.totpDeviceNameLabel}
          </label>
          <input
            id="passkey-label"
            type="text"
            value={label}
            onChange={(e) => setLabel(e.target.value)}
            placeholder={t.webauthnDevicePlaceholder}
            className="sso-input"
          />
          <p className="mt-1.5 mb-0 text-xs text-[var(--text-secondary)]">
            {t.webauthnOsHint}
          </p>
        </div>

        <button
          id="registerWebAuthn"
          type="submit"
          disabled={busy}
          className="sso-btn-primary"
        >
          {busy ? t.webauthnWaitingPrompt : t.webauthnRegButton}
        </button>
      </form>

      {kcContext.isAppInitiatedAction && (
        <form action={kcContext.url.loginAction} method="post" className="mt-3">
          <button
            id="cancelWebAuthnAIA"
            type="submit"
            name="cancel-aia"
            value="true"
            className="sso-btn-secondary w-full"
          >
            {t.cancelAction}
          </button>
        </form>
      )}
    </Template>
  );
}
