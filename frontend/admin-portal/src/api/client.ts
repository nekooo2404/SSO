import type {
  AccessRequestView,
  AdminMeResponse,
  ApiErrorBody,
  AppApprovalResponse,
  AppResponse,
  ApprovalDecisionRequest,
  ApprovalRequestResponse,
  AuditLogResponse,
  CreateCoreHrmEmployeeRequest,
  CreateLocalUserRequest,
  CreateTenantRequest,
  DashboardSummaryResponse,
  DecommissionRequest,
  DeleteUserRequest,
  EmailDiscoveryResult,
  EmployeeGovernanceView,
  FinalizeDecommissionResponse,
  FinalizeOffboardResponse,
  FinalizeUserDeleteResponse,
  HrmSyncStatusResponse,
  IpChangeRequest,
  LogoutResponse,
  OffboardRequest,
  OutboxEventResponse,
  ProductCatalogResponse,
  ProvisionCompanyOwnerRequest,
  PublicTenantOption,
  RegisterAppRequest,
  ResetMfaResult,
  RevokeSessionsResult,
  SecretHandoffResult,
  TenantApprovalResponse,
  TenantGovernanceOverview,
  TenantHrmConfigView,
  TenantResponse,
  TrustStatusResponse,
  UpdateCommercialProfileRequest,
  UpdateTenantBrandingRequest,
  UpdateTenantRequest,
  UpdateUserRequest,
  UpsertTenantEntitlementRequest,
  UpsertTenantHrmConfigRequest,
  UpsertTenantHrmConfigResponse,
  UpsertUserGrantRequest,
  UserApprovalResponse,
  UserResponse,
  UserSecurityOverviewResponse
} from "./types";

export class StepUpRequiredError extends Error {
  readonly status = 403;
  readonly code = "STEP_UP_REQUIRED";
  readonly maxAge: number;
  readonly requiredAcr?: string;
  readonly reason?: string;

  constructor(maxAge: number, requiredAcr?: string, reason?: string) {
    super(`Step-up MFA re-authentication required (maxAge=${maxAge}s${requiredAcr ? `, acr=${requiredAcr}` : ""})`);
    this.name = "StepUpRequiredError";
    this.maxAge = maxAge;
    this.requiredAcr = requiredAcr;
    this.reason = reason;
  }
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly body?: ApiErrorBody;

  constructor(status: number, code: string, message: string, body?: ApiErrorBody) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.body = body;
  }
}

type StepUpHandler = (maxAge: number, requiredAcr?: string) => void;

const MUTATING_METHODS = new Set(["POST", "PUT", "PATCH", "DELETE"]);

function readXsrfTokenFromCookie(): string | null {
  if (typeof document === "undefined" || !document.cookie) {
    return null;
  }
  const cookies = document.cookie.split(";");
  for (const raw of cookies) {
    const trimmed = raw.trim();
    if (trimmed.startsWith("XSRF-TOKEN=")) {
      const rawValue = trimmed.slice("XSRF-TOKEN=".length);
      try {
        return decodeURIComponent(rawValue);
      } catch {
        return rawValue;
      }
    }
  }
  return null;
}

function generateCorrelationId(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return crypto.randomUUID();
  }
  return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (c) => {
    const r = Math.floor(Math.random() * 16);
    const v = c === "x" ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

function buildQuery(params: Record<string, string | number | undefined | null>): string {
  const qs = new URLSearchParams();
  for (const [key, val] of Object.entries(params)) {
    if (val !== undefined && val !== null) {
      const str = String(val).trim();
      if (str !== "") {
        qs.set(key, str);
      }
    }
  }
  const encoded = qs.toString();
  return encoded ? `?${encoded}` : "";
}

class AdminApiClient {
  private baseUrl: string;
  private stepUpHandler: StepUpHandler | null = null;
  // In-memory only for explicit dev context; NEVER persisted to localStorage or sessionStorage.
  private inMemoryDevBearerToken: string | null = null;

  constructor(baseUrl = "") {
    this.baseUrl = baseUrl;
  }

  onStepUpRequired(handler: StepUpHandler | null): () => void {
    this.stepUpHandler = handler;
    return () => {
      if (this.stepUpHandler === handler) {
        this.stepUpHandler = null;
      }
    };
  }

  setDevBearerToken(token: string | null): void {
    this.inMemoryDevBearerToken = token && token.trim() !== "" ? token.trim() : null;
  }

  async request<T>(path: string, init: RequestInit = {}): Promise<T> {
    const method = (init.method ?? "GET").toUpperCase();
    const headers = new Headers(init.headers);

    if (!headers.has("Accept")) {
      headers.set("Accept", "application/json");
    }
    if (!headers.has("X-Correlation-Id")) {
      headers.set("X-Correlation-Id", generateCorrelationId());
    }
    if (init.body !== undefined && !headers.has("Content-Type")) {
      headers.set("Content-Type", "application/json");
    }
    if (MUTATING_METHODS.has(method) && !headers.has("X-XSRF-TOKEN")) {
      const xsrf = readXsrfTokenFromCookie();
      if (xsrf) {
        headers.set("X-XSRF-TOKEN", xsrf);
      }
    }
    if (this.inMemoryDevBearerToken && !headers.has("Authorization")) {
      headers.set("Authorization", `Bearer ${this.inMemoryDevBearerToken}`);
    }

    const response = await fetch(`${this.baseUrl}${path}`, {
      ...init,
      method,
      headers,
      credentials: "include"
    });

    const contentType = response.headers.get("Content-Type") ?? "";
    let parsed: unknown = undefined;
    if (response.status !== 204) {
      const rawText = await response.text();
      if (rawText.length > 0) {
        if (contentType.includes("application/json") || rawText.trim().startsWith("{") || rawText.trim().startsWith("[")) {
          try {
            parsed = JSON.parse(rawText);
          } catch {
            parsed = { message: rawText };
          }
        } else {
          parsed = { message: rawText };
        }
      }
    }

    if (!response.ok) {
      const errBody = (parsed && typeof parsed === "object" ? parsed : {}) as ApiErrorBody;
      if (response.status === 403 && errBody.error === "STEP_UP_REQUIRED") {
        const maxAge = typeof errBody.maxAge === "number" ? errBody.maxAge : 900;
        const requiredAcr = typeof errBody.requiredAcr === "string" && errBody.requiredAcr.trim() !== ""
          ? errBody.requiredAcr.trim()
          : undefined;
        const reason = typeof errBody.reason === "string" ? errBody.reason : undefined;
        if (requiredAcr) {
          this.stepUpHandler?.(maxAge, requiredAcr);
        } else {
          this.stepUpHandler?.(maxAge);
        }
        throw new StepUpRequiredError(maxAge, requiredAcr, reason);
      }
      throw new ApiError(
        response.status,
        errBody.error ?? "HTTP_ERROR",
        errBody.message ?? `Request failed with status ${response.status}`,
        errBody
      );
    }

    return parsed as T;
  }

  getMe(): Promise<AdminMeResponse> {
    return this.request<AdminMeResponse>("/api/v1/auth/me");
  }

  listPublicTenants(): Promise<PublicTenantOption[]> {
    return this.request<PublicTenantOption[]>("/api/v1/auth/tenants");
  }

  discoverByEmail(email: string): Promise<EmailDiscoveryResult> {
    return this.request<EmailDiscoveryResult>("/api/v1/auth/discover", {
      method: "POST",
      body: JSON.stringify({ email })
    });
  }

  async logout(): Promise<LogoutResponse> {
    const res = await this.request<LogoutResponse | undefined>("/api/v1/auth/logout", {
      method: "POST"
    });
    return res ?? {};
  }

  getDashboardSummary(): Promise<DashboardSummaryResponse> {
    return this.request<DashboardSummaryResponse>("/api/v1/admin/dashboard/summary");
  }

  listTenants(): Promise<TenantResponse[]> {
    return this.request<TenantResponse[]>("/api/v1/admin/tenants");
  }

  createTenant(req: CreateTenantRequest): Promise<TenantApprovalResponse> {
    return this.request<TenantApprovalResponse>("/api/v1/admin/tenants", {
      method: "POST",
      body: JSON.stringify(req)
    });
  }

  updateTenant(id: string, req: UpdateTenantRequest): Promise<TenantResponse> {
    return this.request<TenantResponse>(`/api/v1/admin/tenants/${encodeURIComponent(id)}`, {
      method: "PATCH",
      body: JSON.stringify(req)
    });
  }

  updateTenantBranding(id: string, req: UpdateTenantBrandingRequest): Promise<TenantResponse> {
    return this.request<TenantResponse>(`/api/v1/admin/tenants/${encodeURIComponent(id)}/branding`, {
      method: "PATCH",
      body: JSON.stringify(req)
    });
  }

  updateTenantMfaPolicy(id: string, mfaPolicy: "DISABLED" | "RISK_BASED" | "REQUIRED_ALL" | "OPTIONAL"): Promise<TenantResponse> {
    return this.request<TenantResponse>(`/api/v1/admin/tenants/${encodeURIComponent(id)}/mfa-policy`, {
      method: "PUT",
      body: JSON.stringify({ mfaPolicy })
    });
  }

  getPublicTrustStatus(lang?: "vi" | "en"): Promise<TrustStatusResponse> {
    return this.request<TrustStatusResponse>(
      `/api/v1/public/trust-status${buildQuery({ lang })}`
    );
  }

  getSecurityOverview(): Promise<UserSecurityOverviewResponse> {
    return this.request<UserSecurityOverviewResponse>("/api/v1/auth/security/overview");
  }

  revokeOwnSession(sessionId: string): Promise<{ revoked: boolean; sessionId: string }> {
    return this.request<{ revoked: boolean; sessionId: string }>(
      `/api/v1/auth/security/sessions/${encodeURIComponent(sessionId)}`,
      { method: "DELETE" }
    );
  }

  revokeOtherOwnSessions(): Promise<{ revokedCount: number; preservedSessionId: string | null }> {
    return this.request<{ revokedCount: number; preservedSessionId: string | null }>(
      "/api/v1/auth/security/sessions/revoke-others",
      { method: "POST" }
    );
  }

  revokeAllOwnSessions(): Promise<{ revokedAll: boolean }> {
    return this.request<{ revokedAll: boolean }>("/api/v1/auth/security/sessions/revoke-all", {
      method: "POST"
    });
  }

  requestMfaSetup(method: "PASSKEY" | "TOTP"): Promise<{ emailSent: boolean; redirectUrl: string; action: string }> {
    return this.request<{ emailSent: boolean; redirectUrl: string; action: string }>(
      "/api/v1/auth/security/mfa/request-setup",
      {
        method: "POST",
        body: JSON.stringify({ method })
      }
    );
  }

  disableOwnTotp(): Promise<{ disabled: boolean; removedCount: number }> {
    return this.request<{ disabled: boolean; removedCount: number }>(
      "/api/v1/auth/security/mfa/disable-totp",
      { method: "POST" }
    );
  }

  removeOwnMfaCredential(credentialId: string): Promise<{ removed: boolean; credentialId: string }> {
    return this.request<{ removed: boolean; credentialId: string }>(
      `/api/v1/auth/security/mfa/credentials/${encodeURIComponent(credentialId)}`,
      { method: "DELETE" }
    );
  }

  getPushConfig(): Promise<{ vapidConfigured: boolean; vapidPublicKey: string | null; subscribedDevices: number }> {
    return this.request<{ vapidConfigured: boolean; vapidPublicKey: string | null; subscribedDevices: number }>(
      "/api/v1/auth/security/push/config"
    );
  }

  subscribePush(payload: { endpoint: string; p256dh: string; auth: string }): Promise<{ subscribed: boolean; id: string }> {
    return this.request<{ subscribed: boolean; id: string }>("/api/v1/auth/security/push/subscribe", {
      method: "POST",
      body: JSON.stringify(payload)
    });
  }

  unsubscribePush(endpoint: string): Promise<{ unsubscribed: boolean }> {
    return this.request<{ unsubscribed: boolean }>(
      `/api/v1/auth/security/push/subscribe${buildQuery({ endpoint })}`,
      { method: "DELETE" }
    );
  }

  sendTestPush(): Promise<{
    attempted: number;
    delivered: number;
    pruned: number;
    vapidConfigured: boolean;
    lastHttpStatus: number;
    error: string | null;
  }> {
    return this.request("/api/v1/auth/security/push/test", { method: "POST" });
  }

  buildAuditExportUrl(params: {
    format: "csv" | "json";
    operationId?: string;
    correlationId?: string;
    tenantId?: string;
    action?: string;
    outcome?: string;
    source?: "ALL" | "MANUAL" | "AUTOMATED";
    q?: string;
    from?: string;
    to?: string;
    limit?: number;
  }): string {
    return `${this.baseUrl}/api/v1/admin/audit-logs/export${buildQuery(params)}`;
  }

  decommissionTenant(id: string, req?: DecommissionRequest): Promise<TenantApprovalResponse> {
    return this.request<TenantApprovalResponse>(
      `/api/v1/admin/tenants/${encodeURIComponent(id)}/decommission`,
      {
        method: "POST",
        body: JSON.stringify(req ?? {})
      }
    );
  }

  finalizeDecommissionTenant(id: string): Promise<FinalizeDecommissionResponse> {
    return this.request<FinalizeDecommissionResponse>(
      `/api/v1/admin/tenants/${encodeURIComponent(id)}/finalize-decommission`,
      { method: "POST" }
    );
  }

  listApps(tenantId?: string): Promise<AppResponse[]> {
    return this.request<AppResponse[]>(`/api/v1/admin/apps${buildQuery({ tenantId })}`);
  }

  registerApp(req: RegisterAppRequest): Promise<AppApprovalResponse> {
    return this.request<AppApprovalResponse>("/api/v1/admin/apps", {
      method: "POST",
      body: JSON.stringify(req)
    });
  }

  finalizeAppRegistration(id: string): Promise<AppResponse> {
    return this.request<AppResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/finalize-registration`,
      { method: "POST" }
    );
  }

  promoteAppPilot(id: string, expectedVersion: number): Promise<AppResponse> {
    return this.request<AppResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/promote-pilot`,
      {
        method: "POST",
        body: JSON.stringify({ expectedVersion })
      }
    );
  }

  activateApp(id: string, expectedVersion: number): Promise<AppResponse> {
    return this.request<AppResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/activate`,
      {
        method: "POST",
        body: JSON.stringify({ expectedVersion })
      }
    );
  }

  secretHandoff(id: string): Promise<SecretHandoffResult> {
    return this.request<SecretHandoffResult>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/secret-handoff`,
      { method: "POST" }
    );
  }

  requestAppIpChange(id: string, req: IpChangeRequest): Promise<AppApprovalResponse> {
    return this.request<AppApprovalResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/ip-changes`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  cutoverAppIpConfig(id: string, configId: string): Promise<AppResponse> {
    return this.request<AppResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/ip-changes/${encodeURIComponent(configId)}/cutover`,
      { method: "POST" }
    );
  }

  rollbackAppIpConfig(id: string, configId: string): Promise<AppResponse> {
    return this.request<AppResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/ip-changes/${encodeURIComponent(configId)}/rollback`,
      { method: "POST" }
    );
  }

  retryAppIpProbe(id: string, configId: string, markExemptNa = false): Promise<AppResponse> {
    return this.request<AppResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/ip-configs/${encodeURIComponent(configId)}/retry-probe`,
      {
        method: "POST",
        body: JSON.stringify({ markExemptNa })
      }
    );
  }

  requestAppOffboard(id: string, req: OffboardRequest): Promise<AppApprovalResponse> {
    return this.request<AppApprovalResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/offboard`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  finalizeAppOffboard(id: string): Promise<FinalizeOffboardResponse> {
    return this.request<FinalizeOffboardResponse>(
      `/api/v1/admin/apps/${encodeURIComponent(id)}/finalize-offboard`,
      { method: "POST" }
    );
  }

  deleteDraftApp(id: string): Promise<void> {
    return this.request<void>(`/api/v1/admin/apps/${encodeURIComponent(id)}`, {
      method: "DELETE"
    });
  }

  listUsers(tenantId?: string): Promise<UserResponse[]> {
    return this.request<UserResponse[]>(`/api/v1/admin/users${buildQuery({ tenantId })}`);
  }

  getHrmSyncStatus(tenantId?: string): Promise<HrmSyncStatusResponse> {
    return this.request<HrmSyncStatusResponse>(`/api/v1/admin/hrm/status${buildQuery({ tenantId })}`);
  }

  triggerHrmSync(tenantId?: string): Promise<HrmSyncStatusResponse> {
    return this.request<HrmSyncStatusResponse>(`/api/v1/admin/hrm/sync${buildQuery({ tenantId })}`, {
      method: "POST"
    });
  }

  listHrmConfigs(): Promise<TenantHrmConfigView[]> {
    return this.request<TenantHrmConfigView[]>("/api/v1/admin/hrm/configs");
  }

  upsertTenantHrmConfig(
    tenantId: string,
    req: UpsertTenantHrmConfigRequest
  ): Promise<UpsertTenantHrmConfigResponse> {
    return this.request<UpsertTenantHrmConfigResponse>(
      `/api/v1/admin/hrm/configs/${encodeURIComponent(tenantId)}`,
      {
        method: "PUT",
        body: JSON.stringify(req)
      }
    );
  }

  rotateTenantHrmSecret(tenantId: string): Promise<UpsertTenantHrmConfigResponse> {
    return this.request<UpsertTenantHrmConfigResponse>(
      `/api/v1/admin/hrm/configs/${encodeURIComponent(tenantId)}/rotate-secret`,
      { method: "POST" }
    );
  }

  createLocalUser(req: CreateLocalUserRequest): Promise<UserResponse> {
    return this.request<UserResponse>("/api/v1/admin/users/local", {
      method: "POST",
      body: JSON.stringify(req)
    });
  }

  updateUser(id: string, req: UpdateUserRequest): Promise<UserResponse> {
    return this.request<UserResponse>(`/api/v1/admin/users/${encodeURIComponent(id)}`, {
      method: "PATCH",
      body: JSON.stringify(req)
    });
  }

  revokeUserSessions(id: string): Promise<RevokeSessionsResult> {
    return this.request<RevokeSessionsResult>(
      `/api/v1/admin/users/${encodeURIComponent(id)}/revoke-sessions`,
      { method: "POST" }
    );
  }

  resetUserMfa(id: string): Promise<ResetMfaResult> {
    return this.request<ResetMfaResult>(
      `/api/v1/admin/users/${encodeURIComponent(id)}/reset-mfa`,
      { method: "POST" }
    );
  }

  requestUserDelete(id: string, req?: DeleteUserRequest): Promise<UserApprovalResponse> {
    return this.request<UserApprovalResponse>(
      `/api/v1/admin/users/${encodeURIComponent(id)}/delete-request`,
      {
        method: "POST",
        body: JSON.stringify(req ?? {})
      }
    );
  }

  finalizeUserDelete(id: string): Promise<FinalizeUserDeleteResponse> {
    return this.request<FinalizeUserDeleteResponse>(
      `/api/v1/admin/users/${encodeURIComponent(id)}/finalize-delete`,
      { method: "POST" }
    );
  }

  listApprovals(): Promise<ApprovalRequestResponse[]> {
    return this.request<ApprovalRequestResponse[]>("/api/v1/admin/approvals");
  }

  approveRequest(id: string, req: ApprovalDecisionRequest): Promise<ApprovalRequestResponse> {
    return this.request<ApprovalRequestResponse>(
      `/api/v1/admin/approvals/${encodeURIComponent(id)}/approve`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  rejectRequest(id: string, req: ApprovalDecisionRequest): Promise<ApprovalRequestResponse> {
    return this.request<ApprovalRequestResponse>(
      `/api/v1/admin/approvals/${encodeURIComponent(id)}/reject`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  withdrawRequest(id: string, req: ApprovalDecisionRequest): Promise<ApprovalRequestResponse> {
    return this.request<ApprovalRequestResponse>(
      `/api/v1/admin/approvals/${encodeURIComponent(id)}/withdraw`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  listAuditLogs(params?: {
    operationId?: string;
    correlationId?: string;
    tenantId?: string;
    action?: string;
    outcome?: string;
    source?: "ALL" | "MANUAL" | "AUTOMATED";
    q?: string;
    from?: string;
    to?: string;
    limit?: number;
    offset?: number;
  }): Promise<AuditLogResponse[]> {
    return this.request<AuditLogResponse[]>(
      `/api/v1/admin/audit-logs${buildQuery(params ?? {})}`
    );
  }

  listOutbox(params?: {
    tenantId?: string;
    status?: string;
    limit?: number;
    offset?: number;
  }): Promise<OutboxEventResponse[]> {
    return this.request<OutboxEventResponse[]>(
      `/api/v1/admin/outbox${buildQuery(params ?? {})}`
    );
  }

  retryOutboxEvent(eventId: string): Promise<OutboxEventResponse> {
    return this.request<OutboxEventResponse>(
      `/api/v1/admin/outbox/${encodeURIComponent(eventId)}/retry`,
      { method: "POST" }
    );
  }

  listProductCatalog(): Promise<ProductCatalogResponse[]> {
    return this.request<ProductCatalogResponse[]>("/api/v1/admin/entitlements/catalog");
  }

  getTenantGovernance(tenantId: string): Promise<TenantGovernanceOverview> {
    return this.request<TenantGovernanceOverview>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}`
    );
  }

  provisionCompanyOwner(
    tenantId: string,
    req: ProvisionCompanyOwnerRequest
  ): Promise<TenantGovernanceOverview> {
    return this.request<TenantGovernanceOverview>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}/owner`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  upsertTenantEntitlement(
    tenantId: string,
    productCode: string,
    req: UpsertTenantEntitlementRequest
  ): Promise<TenantGovernanceOverview> {
    return this.request<TenantGovernanceOverview>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}/products/${encodeURIComponent(productCode)}`,
      {
        method: "PUT",
        body: JSON.stringify(req)
      }
    );
  }

  setProductAppAdmins(
    tenantId: string,
    productCode: string,
    identityIds: string[]
  ): Promise<TenantGovernanceOverview> {
    return this.request<TenantGovernanceOverview>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}/products/${encodeURIComponent(productCode)}/admins`,
      {
        method: "PUT",
        body: JSON.stringify({ identityIds })
      }
    );
  }

  createCoreHrmEmployee(
    tenantId: string,
    req: CreateCoreHrmEmployeeRequest
  ): Promise<EmployeeGovernanceView> {
    return this.request<EmployeeGovernanceView>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}/employees`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  setEmployeeTemporaryPassword(
    tenantId: string,
    identityId: string,
    temporaryPassword: string
  ): Promise<TenantGovernanceOverview> {
    return this.request<TenantGovernanceOverview>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}/employees/${encodeURIComponent(identityId)}/temporary-password`,
      {
        method: "POST",
        body: JSON.stringify({ temporaryPassword })
      }
    );
  }

  upsertUserAppGrant(
    tenantId: string,
    identityId: string,
    req: UpsertUserGrantRequest
  ): Promise<TenantGovernanceOverview> {
    return this.request<TenantGovernanceOverview>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}/users/${encodeURIComponent(identityId)}/grants`,
      {
        method: "PUT",
        body: JSON.stringify(req)
      }
    );
  }

  updateCommercialProfile(
    tenantId: string,
    req: UpdateCommercialProfileRequest
  ): Promise<TenantGovernanceOverview> {
    return this.request<TenantGovernanceOverview>(
      `/api/v1/admin/entitlements/tenants/${encodeURIComponent(tenantId)}/commercial`,
      {
        method: "PUT",
        body: JSON.stringify(req)
      }
    );
  }

  listAccessRequests(tenantId?: string): Promise<AccessRequestView[]> {
    return this.request<AccessRequestView[]>(
      `/api/v1/admin/entitlements/access-requests${buildQuery({ tenantId })}`
    );
  }

  decideAccessRequest(
    id: string,
    approve: boolean,
    decisionNote?: string
  ): Promise<AccessRequestView> {
    return this.request<AccessRequestView>(
      `/api/v1/admin/entitlements/access-requests/${encodeURIComponent(id)}/decide`,
      {
        method: "POST",
        body: JSON.stringify({ approve, decisionNote })
      }
    );
  }

  submitWorkspaceAccessRequest(req: {
    productCode: string;
    moduleCode?: string;
    featureCode?: string;
    reason?: string;
  }): Promise<AccessRequestView> {
    return this.request<AccessRequestView>("/api/v1/workspace/access-requests", {
      method: "POST",
      body: JSON.stringify(req)
    });
  }

  listSilos(): Promise<import("./types").SiloDeploymentView[]> {
    return this.request<import("./types").SiloDeploymentView[]>("/api/v1/admin/silos");
  }

  bootstrapSilo(
    tenantId: string,
    req: import("./types").BootstrapSiloRequest
  ): Promise<import("./types").SiloBootstrapResult> {
    return this.request<import("./types").SiloBootstrapResult>(
      `/api/v1/admin/tenants/${encodeURIComponent(tenantId)}/silo/bootstrap`,
      {
        method: "POST",
        body: JSON.stringify(req)
      }
    );
  }

  probeSilo(tenantId: string): Promise<import("./types").SiloDeploymentView> {
    return this.request<import("./types").SiloDeploymentView>(
      `/api/v1/admin/tenants/${encodeURIComponent(tenantId)}/silo/probe`,
      { method: "POST" }
    );
  }

  pushSiloEntitlements(
    tenantId: string,
    productCode = "qsystem"
  ): Promise<import("./types").SiloPushResult> {
    return this.request<import("./types").SiloPushResult>(
      `/api/v1/admin/tenants/${encodeURIComponent(tenantId)}/silo/push-entitlements${buildQuery({ productCode })}`,
      { method: "POST" }
    );
  }

  rotateSiloSecret(tenantId: string): Promise<import("./types").SiloBootstrapResult> {
    return this.request<import("./types").SiloBootstrapResult>(
      `/api/v1/admin/tenants/${encodeURIComponent(tenantId)}/silo/rotate-secret`,
      { method: "POST" }
    );
  }
}

export const apiClient = new AdminApiClient();
