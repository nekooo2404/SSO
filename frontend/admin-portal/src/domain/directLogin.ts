/**
 * Helpers for the unified single-page 3-row SSO login (Unit + Email + Password).
 *
 * Security invariants:
 * - Passwords are NEVER sent to management-api or placed in URL query strings / localStorage.
 * - Direct submission fetches the same-origin OAuth2 authorization entry point to establish
 *   the Spring Security OIDC state/PKCE session + Keycloak AUTH_SESSION_ID cookie, extracts
 *   Keycloak's same-origin loginAction URL, and submits a native HTML POST form straight to
 *   Keycloak. This preserves 100% standard OIDC Authorization Code + PKCE, Keycloak SSO
 *   cookies for downstream apps (QSystem), UPDATE_PASSWORD, TOTP/MFA, and Passkeys.
 */

const SAFE_REALM_PATTERN = /^[a-z0-9][a-z0-9-]{0,62}$/i;

export function isSafeRealmSlug(slug: string): boolean {
  return SAFE_REALM_PATTERN.test(slug.trim());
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
    try {
      candidate = JSON.parse(`"${kcMatch[1]}"`) as string;
    } catch {
      candidate = kcMatch[1];
    }
  }

  // 2. Fallback: standard HTML <form id="kc-form-login" ... action="...">
  if (!candidate) {
    const formMatch = html.match(/<form[^>]*id=["']kc-form-login["'][^>]*action=["']([^"']+)["']/i);
    if (formMatch && formMatch[1]) {
      candidate = formMatch[1].replace(/&amp;/g, "&");
    }
  }

  if (!candidate) {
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

export interface DirectOidcLoginResult {
  status: "submitted" | "already_authenticated" | "invalid_unit" | "fallback_redirect";
  redirectUrl?: string;
}

export function postNativeCredentialsForm(
  actionUrl: string,
  username: string,
  password: string
): void {
  const form = document.createElement("form");
  form.method = "POST";
  form.action = actionUrl;
  form.style.display = "none";

  const fields: Record<string, string> = {
    username,
    password,
    credentialId: ""
  };
  for (const [name, value] of Object.entries(fields)) {
    const input = document.createElement("input");
    input.type = "hidden";
    input.name = name;
    input.value = value;
    form.appendChild(input);
  }

  document.body.appendChild(form);
  form.submit();
}

/**
 * Starts a real same-origin OIDC Authorization Code + PKCE flow for `realmSlug` and submits
 * credentials directly to Keycloak's `loginAction` URL via native POST form.
 */
export async function executeDirectOidcPasswordLogin(params: {
  realmSlug: string;
  username: string;
  password: string;
  promptSuffix?: string;
  submitForm?: (actionUrl: string, username: string, password: string) => void;
}): Promise<DirectOidcLoginResult> {
  const authPath = `/oauth2/authorization/${encodeURIComponent(params.realmSlug)}${params.promptSuffix ?? ""}`;
  const submitForm = params.submitForm ?? postNativeCredentialsForm;

  try {
    const res = await fetch(authPath, {
      method: "GET",
      credentials: "include",
      redirect: "follow"
    });

    const finalUrl = res.url || "";
    if (finalUrl.includes("auth_error=")) {
      return { status: "invalid_unit" };
    }

    if (res.status === 404 || res.status === 400) {
      return { status: "invalid_unit" };
    }

    const html = await res.text();
    const loginAction = extractKeycloakLoginAction(html, window.location.origin);

    if (loginAction) {
      submitForm(loginAction, params.username, params.password);
      return { status: "submitted" };
    }

    // If Keycloak already had a live SSO session and completed the OIDC callback back to "/"
    if (res.ok && finalUrl) {
      try {
        const parsed = new URL(finalUrl, window.location.origin);
        if (parsed.origin === window.location.origin && (parsed.pathname === "/" || parsed.pathname === "")) {
          return { status: "already_authenticated", redirectUrl: "/" };
        }
      } catch {
        // fall through to standard redirect
      }
    }

    return { status: "fallback_redirect", redirectUrl: authPath };
  } catch {
    return { status: "fallback_redirect", redirectUrl: authPath };
  }
}
