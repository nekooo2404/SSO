import { useRef, useState } from "react";
import { Template } from "../Template";
import { getMessages } from "../i18n";

const VALID_USER_VERIFICATIONS = new Set<UserVerificationRequirement>([
  "required",
  "preferred",
  "discouraged"
]);

const VALID_TRANSPORTS = new Set<AuthenticatorTransport>([
  "usb",
  "nfc",
  "ble",
  "hybrid",
  "internal"
]);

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

export function bytesToBase64Url(buf: ArrayBuffer): string {
  const bytes = new Uint8Array(buf);
  let binary = "";
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function buildWebauthnRequestOptions(kcContext: any): PublicKeyCredentialRequestOptions {
  const challengeBytes = base64UrlToBytes(String(kcContext.challenge ?? ""));
  const rawAuthenticators: any[] = kcContext.authenticators?.authenticators ?? [];
  const allowCredentials: PublicKeyCredentialDescriptor[] = rawAuthenticators
    .filter((a) => typeof a?.credentialId === "string" && a.credentialId.trim() !== "")
    .map((a) => {
      const rawTransports: string[] = Array.isArray(a.transports?.displayNameProperties)
        ? a.transports.displayNameProperties
        : Array.isArray(a.transports)
          ? a.transports
          : [];
      const transports = rawTransports
        .map((tr) => String(tr).trim().toLowerCase())
        .filter((tr): tr is AuthenticatorTransport =>
          VALID_TRANSPORTS.has(tr as AuthenticatorTransport)
        );
      return {
        id: base64UrlToBytes(String(a.credentialId).trim()),
        type: "public-key" as const,
        ...(transports.length > 0 ? { transports } : {})
      };
    });

  const rawUv = String(kcContext.userVerification ?? "").trim().toLowerCase();
  const userVerification: UserVerificationRequirement = VALID_USER_VERIFICATIONS.has(
    rawUv as UserVerificationRequirement
  )
    ? (rawUv as UserVerificationRequirement)
    : "required";

  const rpId = typeof kcContext.rpId === "string" && kcContext.rpId.trim() !== ""
    ? kcContext.rpId.trim()
    : undefined;

  return {
    challenge: challengeBytes,
    ...(rpId ? { rpId } : {}),
    allowCredentials,
    userVerification,
    timeout: 120000
  };
}

export function WebauthnAuthenticate({ kcContext }: { kcContext: any }) {
  const t = getMessages(kcContext.locale?.currentLanguageTag);
  const formRef = useRef<HTMLFormElement>(null);
  const [busy, setBusy] = useState(false);
  const [localError, setLocalError] = useState<string | null>(null);

  const handleAuthenticate = async () => {
    setLocalError(null);
    if (
      typeof window === "undefined" ||
      !window.isSecureContext ||
      typeof window.PublicKeyCredential === "undefined" ||
      !navigator.credentials?.get
    ) {
      setLocalError(t.webauthnUnsupportedError);
      return;
    }

    setBusy(true);
    try {
      const publicKey = buildWebauthnRequestOptions(kcContext);
      const assertion = (await navigator.credentials.get({
        publicKey
      })) as PublicKeyCredential | null;

      if (!assertion || !formRef.current) {
        setBusy(false);
        return;
      }
      const resp = assertion.response as AuthenticatorAssertionResponse;

      (formRef.current.elements.namedItem("clientDataJSON") as HTMLInputElement).value =
        bytesToBase64Url(resp.clientDataJSON);
      (formRef.current.elements.namedItem("authenticatorData") as HTMLInputElement).value =
        bytesToBase64Url(resp.authenticatorData);
      (formRef.current.elements.namedItem("signature") as HTMLInputElement).value =
        bytesToBase64Url(resp.signature);
      (formRef.current.elements.namedItem("credentialId") as HTMLInputElement).value = assertion.id;
      if (resp.userHandle) {
        (formRef.current.elements.namedItem("userHandle") as HTMLInputElement).value =
          bytesToBase64Url(resp.userHandle);
      }
      (formRef.current.elements.namedItem("error") as HTMLInputElement).value = "";
      formRef.current.submit();
    } catch (err: any) {
      setBusy(false);
      const errName = String(err?.name ?? "");
      if (errName === "NotAllowedError" || errName === "AbortError") {
        setLocalError(t.webauthnCancelledError);
      } else {
        setLocalError(err?.message || t.webauthnCancelledError);
      }
    }
  };

  return (
    <Template kcContext={kcContext} title={t.webauthnAuthTitle} subtitle={t.webauthnAuthSubtitle}>
      {localError && (
        <div role="alert" className="mb-4 sso-alert-error">
          {localError}
        </div>
      )}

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
          disabled={busy}
          onClick={() => void handleAuthenticate()}
          className="sso-btn-primary"
        >
          <svg
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.6"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <circle cx="8" cy="14.5" r="3.5" />
            <path d="m10.7 12 8.3-8.3M16.5 6.2l2 2M14 8.7l2 2" />
          </svg>
          {busy ? t.webauthnWaitingPrompt : t.webauthnAuthButton}
        </button>
      </form>

      {kcContext.auth?.showTryAnotherWayLink && (
        <form
          id="kc-select-try-another-way-form"
          action={kcContext.url.loginAction}
          method="post"
          className="mt-5 border-t border-[var(--border-subtle)] pt-4 text-center"
        >
          <input type="hidden" name="tryAnotherWay" value="on" />
          <button
            id="try-another-way"
            type="submit"
            className="text-sm font-medium sso-link bg-transparent border-0 cursor-pointer"
          >
            {t.tryAnotherWay}
          </button>
        </form>
      )}
    </Template>
  );
}
