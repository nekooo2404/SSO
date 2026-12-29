import type { ActiveSessionView } from "../api/types";

export interface ResolvedSessionRow extends ActiveSessionView {
  isCurrent: boolean;
}

export interface WebPushDualState {
  permissionState: "unsupported" | "default" | "granted" | "denied";
  subscriptionState: "unsupported" | "unsubscribed" | "subscribed";
  canRegisterDevice: boolean;
  canSendTest: boolean;
}

/**
 * Identifies the active current session strictly from the backend OIDC `sid` claim
 * (or server-annotated `session.current === true`), NEVER by guessing via IP address.
 */
export function resolveSecuritySessions(
  sessions: ActiveSessionView[],
  currentSessionId: string | null | undefined
): ResolvedSessionRow[] {
  const normalizedCurrent = currentSessionId?.trim() || null;
  return sessions.map((s) => ({
    ...s,
    isCurrent:
      s.current === true ||
      (normalizedCurrent !== null && s.id === normalizedCurrent)
  }));
}

export function resolveWebPushState(
  permission: string,
  subscribedDevices: number,
  browserSupported: boolean
): WebPushDualState {
  if (permission === "unsupported") {
    return {
      permissionState: "unsupported",
      subscriptionState: "unsupported",
      canRegisterDevice: false,
      canSendTest: false
    };
  }
  const normalizedPerm =
    permission === "granted" || permission === "denied" ? permission : "default";
  const hasDevices = subscribedDevices > 0;
  return {
    permissionState: normalizedPerm,
    subscriptionState: hasDevices ? "subscribed" : "unsubscribed",
    canRegisterDevice: browserSupported && normalizedPerm !== "denied",
    canSendTest: browserSupported && normalizedPerm === "granted" && hasDevices
  };
}

const UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
const LOWER = "abcdefghjkmnpqrstuvwxyz";
const DIGITS = "23456789";
const SYMBOLS = "@#$!%&*";
const ALL_CHARS = UPPER + LOWER + DIGITS + SYMBOLS;

/**
 * Generates a policy-compliant 14-character temporary password (guaranteed uppercase,
 * lowercase, digit, symbol, avoiding ambiguous 0/O/1/l/I characters).
 */
export function generateStrongTempPassword(length = 14): string {
  const targetLen = Math.max(12, length);
  const pick = (pool: string): string => {
    if (typeof crypto !== "undefined" && typeof crypto.getRandomValues === "function") {
      const buf = new Uint32Array(1);
      crypto.getRandomValues(buf);
      return pool[buf[0] % pool.length];
    }
    return pool[Math.floor(Math.random() * pool.length)];
  };

  const chars = [pick(UPPER), pick(LOWER), pick(DIGITS), pick(SYMBOLS)];
  while (chars.length < targetLen) {
    chars.push(pick(ALL_CHARS));
  }
  for (let i = chars.length - 1; i > 0; i--) {
    const buf = new Uint32Array(1);
    const j =
      typeof crypto !== "undefined" && typeof crypto.getRandomValues === "function"
        ? (crypto.getRandomValues(buf), buf[0] % (i + 1))
        : Math.floor(Math.random() * (i + 1));
    [chars[i], chars[j]] = [chars[j], chars[i]];
  }
  return chars.join("");
}
