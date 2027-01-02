/**
 * Helpers for the unified single-page 3-row SSO login (Unit + Email + Password).
 *
 * Security invariants:
 * - Passwords are NEVER sent to management-api or placed in URL query strings / localStorage.
 * - Direct submission fetches the same-origin OAuth2 authorization entry point to establish
 *   the Spring Security OIDC state/PKCE session + Keycloak AUTH_SESSION_ID cookie, extracts
 *   Keycloak's same-origin loginAction URL, and submits credentials via same-origin fetch POST
 *   straight to Keycloak.
 * - When credentials are invalid or the account is locked, Keycloak returns HTTP 200 with
 *   `login.ftl` — the browser stays on the single 3-row login page and shows an inline error
 *   instead of redirecting to a second Keycloak login screen.
 * - When credentials succeed, standard OIDC Authorization Code + PKCE completes (or advances
 *   cleanly to post-password challenges such as 2FA/TOTP, Passkey, or UPDATE_PASSWORD),
 *   preserving Keycloak SSO cookies for downstream apps (QSystem).
 */

const SAFE_REALM_PATTERN = /^[a-z0-9][a-z0-9-]{0,62}$/i;

export function isSafeRealmSlug(slug: string): boolean {
  return SAFE_REALM_PATTERN.test(slug.trim());
}

function validateSameOriginRealmUrl(candidate: string | null, expectedOrigin: string): string | null {
  if (!candidate || !expectedOrigin) {
    return null;
  }
  try {
    const parsed = new URL(candidate, expectedOrigin);
    if (parsed.origin !== expectedOrigin) {
      return null;
    }
    if (!parsed.pathname.startsWith("/realms/")) {
      return null;
    }
    return parsed.toString();
  } catch {
    return null;
  }
}

function decodeJsonStringLiteral(raw: string): string {
  try {
    return JSON.parse(`"${raw}"`) as string;
  } catch {
    return raw.replace(/\\\//g, "/");
  }
}

/**
 * Extracts and validates Keycloak's same-origin `loginAction` URL from Keycloakify or
 * standard Keycloak login HTML. Returns null if absent or not strictly same-origin `/realms/...`.
 */
export function extractKeycloakLoginAction(html: string, expectedOrigin: string): string | null {
  if (!html || !expectedOrigin) {
    return null;
  }

  let candidate: string | null = null;

  // 1. Keycloakify embeds `"loginAction": "https://.../realms/.../login-actions/authenticate?..."`
  const kcMatch = html.match(/"loginAction"\s*:\s*"((?:\\.|[^"\\])+)"/);
  if (kcMatch && kcMatch[1]) {
    candidate = decodeJsonStringLiteral(kcMatch[1]);
  }

  // 2. Fallback: standard HTML <form id="kc-form-login" ... action="...">
  if (!candidate) {
    const formMatch = html.match(/<form[^>]*id=["']kc-form-login["'][^>]*action=["']([^"']+)["']/i);
    if (formMatch && formMatch[1]) {
      candidate = formMatch[1].replace(/&amp;/g, "&");
    }
  }

  return validateSameOriginRealmUrl(candidate, expectedOrigin);
}

/**
 * Extracts Keycloak's same-origin `loginUrl` (used to resume an active auth session at its
 * current step, e.g. OTP/2FA, without carrying a stale session_code).
 */
export function extractKeycloakLoginUrl(html: string, expectedOrigin: string): string | null {
  if (!html || !expectedOrigin) {
    return null;
  }
  const match = html.match(/"loginUrl"\s*:\s*"((?:\\.|[^"\\])+)"/);
  if (!match || !match[1]) {
    return null;
  }
  return validateSameOriginRealmUrl(decodeJsonStringLiteral(match[1]), expectedOrigin);
}

/**
 * Extracts Keycloak's pre-filled `login.username` (useful during Step-Up `max_age` re-auth
 * when Keycloak pre-binds the active session username).
 */
export function extractKeycloakLoginUsername(html: string): string | null {
  if (!html) {
    return null;
  }
  const loginBlock = html.match(/"login"\s*:\s*\{([\s\S]*?)\}/);
  if (loginBlock) {
    const userMatch = loginBlock[1].match(/"username"\s*:\s*"((?:\\.|[^"\\])+)"/);
    if (userMatch && userMatch[1]) {
      return decodeJsonStringLiteral(userMatch[1]).trim() || null;
    }
  }
  return null;
}

/**
 * Checks whether Keycloak's `login.ftl` hides the username field (re-authentication mode).
 */
export function extractKeycloakUsernameHidden(html: string): boolean {
  if (!html) {
    return false;
  }
  return /"usernameHidden"\s*:\s*true/.test(html);
}

/**
 * Checks whether Keycloak's `login.ftl` exposes a "Try another way" (Passkey / WebAuthn) option.
 */
export function hasKeycloakTryAnotherWay(html: string): boolean {
  if (!html) {
    return false;
  }
  return /"showTryAnotherWayLink"\s*:\s*true/.test(html) || /name=["']tryAnotherWay["']/i.test(html);
}

/**
 * Extracts Keycloak's rendered FreeMarker template `pageId` (e.g. `login.ftl`, `login-otp.ftl`,
 * `login-update-password.ftl`, `login-config-totp.ftl`, `webauthn-authenticate.ftl`).
 */
export function extractKeycloakPageId(html: string): string | null {
  if (!html) {
    return null;
  }
  const patterns = [
    /kcContext\.pageId\s*=\s*["']([^"']+)["']/,
    /kcContext\.ftlTemplateFileName\s*=\s*["']([^"']+)["']/,
    /"pageId"\s*:\s*"([^"]+)"/
  ];
  for (const pattern of patterns) {
    const match = html.match(pattern);
    if (match && match[1]) {
      return match[1].trim().toLowerCase();
    }
  }
  if (/<form[^>]*id=["']kc-form-login["']/i.test(html)) {
    return "login.ftl";
  }
  return null;
}

/**
 * Extracts Keycloak's error summary text if the response contains a Keycloak `message` error object.
 */
export function extractKeycloakErrorSummary(html: string): string | null {
  if (!html) {
    return null;
  }
  const msgBlock = html.match(/"message"\s*:\s*\{([\s\S]*?)\}/);
  if (!msgBlock) {
    return null;
  }
  const body = msgBlock[1];
  const isError = /"type"\s*:\s*"error"/.test(body) || /"error"\s*:\s*true/.test(body);
  if (!isError) {
    return null;
  }
  const summaryMatch = body.match(/"summary"\s*:\s*"((?:\\.|[^"\\])+)"/);
  if (summaryMatch && summaryMatch[1]) {
    return decodeJsonStringLiteral(summaryMatch[1]).trim();
  }
  return "Invalid credentials";
}

function isPortalRootUrl(rawUrl: string, expectedOrigin: string): boolean {
  if (!rawUrl || !expectedOrigin) {
    return false;
  }
  try {
    const parsed = new URL(rawUrl, expectedOrigin);
    if (parsed.origin !== expectedOrigin) {
      return false;
    }
    if (parsed.searchParams.has("auth_error")) {
      return false;
    }
    return parsed.pathname === "/" || parsed.pathname === "";
  } catch {
    return false;
  }
}

export type DirectOidcLoginResult =
  | { status: "authenticated"; redirectUrl: string }
  | { status: "invalid_credentials"; detail?: string }
  | { status: "session_expired" }
  | { status: "challenge_redirect"; redirectUrl: string }
  | { status: "passkey_unavailable" }
  | { status: "invalid_unit" }
  | { status: "network_error" };

/**
 * Starts a real same-origin OIDC Authorization Code + PKCE flow for `realmSlug` and submits
 * credentials directly to Keycloak's `loginAction` URL via same-origin `fetch` POST.
 *
 * Invalid credentials and Step-Up re-authentication NEVER navigate the browser to Keycloak's
 * second `login.ftl` screen.
 */
export async function executeDirectOidcPasswordLogin(params: {
  realmSlug: string;
  username: string;
  password: string;
  promptSuffix?: string;
}): Promise<DirectOidcLoginResult> {
  const origin = window.location.origin;
  const authPath = `/oauth2/authorization/${encodeURIComponent(params.realmSlug)}${params.promptSuffix ?? ""}`;

  try {
    // Step 1: Establish Spring Security OIDC state/PKCE + Keycloak AUTH_SESSION_ID cookie
    const initRes = await fetch(authPath, {
      method: "GET",
      credentials: "include",
      redirect: "follow"
    });

    const initUrl = initRes.url || "";
    if (initUrl.includes("auth_error=expired")) {
      return { status: "session_expired" };
    }
    if (initUrl.includes("auth_error=") || initRes.status === 404 || initRes.status === 400) {
      return { status: "invalid_unit" };
    }
    if (initRes.ok && isPortalRootUrl(initUrl, origin)) {
      return { status: "authenticated", redirectUrl: "/" };
    }

    const initHtml = await initRes.text();
    const loginAction = extractKeycloakLoginAction(initHtml, origin);
    const initPageId = extractKeycloakPageId(initHtml);

    // If Keycloak already bypassed password (e.g., Step-Up MFA going straight to OTP/WebAuthn
    // or a required action), hand off directly to that post-password challenge — never `login.ftl`.
    if (initPageId && initPageId !== "login.ftl") {
      if (initPageId === "login-page-expired.ftl") {
        return { status: "session_expired" };
      }
      const nextChallengeUrl =
        loginAction ??
        extractKeycloakLoginUrl(initHtml, origin) ??
        validateSameOriginRealmUrl(initUrl, origin);
      if (nextChallengeUrl) {
        return { status: "challenge_redirect", redirectUrl: nextChallengeUrl };
      }
      return { status: "network_error" };
    }

    if (!loginAction) {
      return { status: "network_error" };
    }

    // Step 2: Submit credentials directly to Keycloak's same-origin loginAction via fetch POST
    const usernameHidden = extractKeycloakUsernameHidden(initHtml);
    const keycloakSessionUsername = extractKeycloakLoginUsername(initHtml);
    const resolvedUsername = usernameHidden
      ? (keycloakSessionUsername ?? params.username.trim())
      : (params.username.trim() || keycloakSessionUsername || "");
    const formBody = new URLSearchParams();
    if (!usernameHidden && resolvedUsername) {
      formBody.set("username", resolvedUsername);
    } else if (usernameHidden && keycloakSessionUsername) {
      formBody.set("username", keycloakSessionUsername);
    }
    formBody.set("password", params.password);
    formBody.set("credentialId", "");

    const postRes = await fetch(loginAction, {
      method: "POST",
      credentials: "include",
      redirect: "follow",
      headers: {
        "Content-Type": "application/x-www-form-urlencoded"
      },
      body: formBody.toString()
    });

    const postUrl = postRes.url || "";
    if (postUrl.includes("auth_error=expired")) {
      return { status: "session_expired" };
    }
    if (postUrl.includes("auth_error=")) {
      return { status: "invalid_credentials" };
    }
    if (postRes.ok && isPortalRootUrl(postUrl, origin)) {
      return { status: "authenticated", redirectUrl: "/" };
    }

    const postHtml = await postRes.text();
    const postPageId = extractKeycloakPageId(postHtml);
    const errorDetail = extractKeycloakErrorSummary(postHtml);

    // Invalid username / password / locked account -> Keycloak re-renders login.ftl -> STAY on 1-page screen!
    if (postPageId === "login.ftl") {
      return {
        status: "invalid_credentials",
        detail: errorDetail ?? undefined
      };
    }

    if (postPageId === "login-page-expired.ftl") {
      return { status: "session_expired" };
    }

    // Password succeeded and Keycloak requires a genuine post-password step (OTP/2FA, Passkey, UPDATE_PASSWORD, CONFIGURE_TOTP...)
    const safePostUrl = validateSameOriginRealmUrl(postUrl, origin);
    if (safePostUrl && safePostUrl.includes("/login-actions/required-action")) {
      return { status: "challenge_redirect", redirectUrl: safePostUrl };
    }

    if (postPageId) {
      const nextChallengeUrl =
        extractKeycloakLoginAction(postHtml, origin) ??
        extractKeycloakLoginUrl(postHtml, origin) ??
        safePostUrl;
      if (nextChallengeUrl) {
        return { status: "challenge_redirect", redirectUrl: nextChallengeUrl };
      }
    }

    if (errorDetail) {
      return { status: "invalid_credentials", detail: errorDetail };
    }

    return { status: "network_error" };
  } catch {
    return { status: "network_error" };
  }
}

/**
 * Initiates a Passkey / WebAuthn flow without exposing Keycloak's password `login.ftl` page.
 * Posts `tryAnotherWay=on` directly to Keycloak's same-origin `loginAction` so the browser jumps
 * straight to the WebAuthn / authenticator-selection challenge.
 */
export async function executeDirectOidcPasskeyStart(params: {
  realmSlug: string;
  promptSuffix?: string;
}): Promise<DirectOidcLoginResult> {
  const origin = window.location.origin;
  const authPath = `/oauth2/authorization/${encodeURIComponent(params.realmSlug)}${params.promptSuffix ?? ""}`;

  try {
    const initRes = await fetch(authPath, {
      method: "GET",
      credentials: "include",
      redirect: "follow"
    });

    const initUrl = initRes.url || "";
    if (initUrl.includes("auth_error=expired")) {
      return { status: "session_expired" };
    }
    if (initUrl.includes("auth_error=") || initRes.status === 404 || initRes.status === 400) {
      return { status: "invalid_unit" };
    }
    if (initRes.ok && isPortalRootUrl(initUrl, origin)) {
      return { status: "authenticated", redirectUrl: "/" };
    }

    const initHtml = await initRes.text();
    const initPageId = extractKeycloakPageId(initHtml);
    const loginAction = extractKeycloakLoginAction(initHtml, origin);

    if (initPageId && initPageId !== "login.ftl") {
      if (initPageId === "login-page-expired.ftl") {
        return { status: "session_expired" };
      }
      const nextUrl =
        loginAction ??
        extractKeycloakLoginUrl(initHtml, origin) ??
        validateSameOriginRealmUrl(initUrl, origin);
      if (nextUrl) {
        return { status: "challenge_redirect", redirectUrl: nextUrl };
      }
      return { status: "passkey_unavailable" };
    }

    if (!loginAction || !hasKeycloakTryAnotherWay(initHtml)) {
      return { status: "passkey_unavailable" };
    }

    const postRes = await fetch(loginAction, {
      method: "POST",
      credentials: "include",
      redirect: "follow",
      headers: {
        "Content-Type": "application/x-www-form-urlencoded"
      },
      body: new URLSearchParams({ tryAnotherWay: "on" }).toString()
    });

    const postUrl = postRes.url || "";
    if (postRes.ok && isPortalRootUrl(postUrl, origin)) {
      return { status: "authenticated", redirectUrl: "/" };
    }

    const postHtml = await postRes.text();
    const postPageId = extractKeycloakPageId(postHtml);
    if (!postPageId || postPageId === "login.ftl") {
      return { status: "passkey_unavailable" };
    }
    if (postPageId === "login-page-expired.ftl") {
      return { status: "session_expired" };
    }

    const nextChallengeUrl =
      extractKeycloakLoginAction(postHtml, origin) ??
      extractKeycloakLoginUrl(postHtml, origin) ??
      validateSameOriginRealmUrl(postUrl, origin);
    if (nextChallengeUrl) {
      return { status: "challenge_redirect", redirectUrl: nextChallengeUrl };
    }

    return { status: "passkey_unavailable" };
  } catch {
    return { status: "network_error" };
  }
}
