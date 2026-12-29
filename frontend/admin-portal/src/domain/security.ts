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
