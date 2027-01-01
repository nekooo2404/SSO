export type AdminRole = "GLOBAL_ADMIN" | "SECURITY_APPROVER" | "TENANT_ADMIN";

export type IsolationMode = "LOGICAL_REALM" | "PHYSICAL_INSTANCE";

export type TenantStatus =
  | "PROVISIONING"
  | "ACTIVE"
  | "DECOMMISSIONING"
  | "DELETED"
  | "FAILED";

export type AppStatus =
  | "DRAFT"
  | "PENDING_NETWORK"
  | "REGISTERED"
  | "PILOT"
  | "ACTIVE"
  | "DETACHED"
  | "DELETED"
  | "FAILED";

export type IpConfigStatus = "STAGED" | "ACTIVE" | "ROLLED_BACK" | "RETIRED";

export type ProbeStatus = "PENDING" | "PASSED" | "FAILED" | "EXEMPT_NA";

export type IdentitySource = "HRM" | "LOCAL" | "AD_LDAP";

export type IdentityStatus = "ACTIVE" | "DISABLED" | "DELETING" | "DELETED";

export type ActionType =
  | "TENANT_CREATE"
  | "TENANT_DELETE"
  | "APP_REGISTER"
  | "APP_IP_CHANGE"
  | "APP_OFFBOARD"
  | "USER_DELETE";

export type ApprovalStatus =
  | "PENDING"
  | "APPROVED"
  | "REJECTED"
  | "WITHDRAWN"
  | "EXPIRED"
  | "EXECUTED"
  | "FAILED";

export interface ApiErrorBody {
  error?: string;
  message?: string;
  maxAge?: number;
  requiredAcr?: string;
  currentAcr?: string;
  reason?: string;
  operation?: string;
}

export type SessionPersona =
  | "GLOBAL_ADMIN"
  | "SECURITY_APPROVER"
  | "COMPANY_OWNER"
  | "TENANT_ADMIN"
  | "APP_ADMIN"
  | "EMPLOYEE";

export interface LauncherAppItem {
  productCode: string;
  displayName: string;
  launchUrl: string | null;
  appRole: string;
  appAdmin: boolean;
  effectiveModules: string[];
  effectiveFeatures: string[];
}

export interface EmailDiscoveryResult {
  matched: boolean;
  tenantSlug: string | null;
  displayName: string | null;
  logoUrl: string | null;
  primaryColor: string | null;
}

export interface AdminMeResponse {
  issuer: string;
  subject: string;
  email: string | null;
  role: AdminRole | null;
  tenantId: string | null;
  authTime: string | null;
  global: boolean;
  persona?: SessionPersona;
  companyOwner?: boolean;
  tenantSlug?: string | null;
  tenantDisplayName?: string | null;
  logoUrl?: string | null;
  primaryColor?: string | null;
  appAdminProducts?: string[];
  entitledApps?: LauncherAppItem[];
  accountConsoleUrl?: string | null;
}

export type MfaPolicy = "DISABLED" | "RISK_BASED" | "REQUIRED_ALL" | "OPTIONAL";

export interface DashboardSummaryResponse {
  totalTenants: number;
  activeTenants: number;
  totalApps: number;
  activeApps: number;
  pendingApprovals: number;
  pendingOutboxEvents: number;
  failedOutboxEvents: number;
  pendingDeliveries: number;
  dlqDeliveries: number;
  securityHealthScore?: number;
  mfaEnforcedTenants?: number;
  brandedTenants?: number;
  pendingApprovalsForMe?: number;
  pendingApprovalsSubmittedByMe?: number;
  oldestPendingApprovalAt?: string | null;
  checkedAt?: string | null;
}

export interface TenantResponse {
  id: string;
  slug: string;
  displayName: string;
  isolationMode: IsolationMode;
  issuerUrl: string | null;
  keycloakEndpoint: string | null;
  vaultSecretPath: string | null;
  status: TenantStatus;
  legalHold: boolean;
  version: number;
  tombstoneAt: string | null;
  createdAt: string;
  updatedAt: string;
  logoUrl?: string | null;
  primaryColor?: string | null;
  mfaPolicy?: MfaPolicy;
}

export interface UpdateTenantBrandingRequest {
  logoUrl?: string | null;
  primaryColor?: string | null;
}

export interface UpdateTenantMfaPolicyRequest {
  mfaPolicy: MfaPolicy;
}

export interface ServiceHealthItem {
  code: string;
  name: string;
  status: "OPERATIONAL" | "DEGRADED" | "OUTAGE" | string;
  latencyMs: number;
  detail: string;
  impactGroup?: "SIGN_IN" | "AUTHENTICATION" | "SYNC" | string;
}

export interface SecurityControlItem {
  code: string;
  title: string;
  status: string;
  description: string;
  specUrl?: string | null;
}

export interface TrustStatusResponse {
  overallStatus: "OPERATIONAL" | "DEGRADED" | string;
  checkedAt: string;
  uptimeTarget: string;
  platformVersion: string;
  activeTenants: number;
  activeApps: number;
  services: ServiceHealthItem[];
  controls: SecurityControlItem[];
}

export interface ActiveSessionView {
  id: string;
  ipAddress: string;
  startedAt: string | null;
  lastAccessAt: string | null;
  clients: string[];
  current?: boolean;
}

export interface SecurityCredentialView {
  id: string;
  type: string;
  label: string;
  createdAt: string | null;
}

export interface UserSecurityOverviewResponse {
  accountLabel: string;
  persona: string;
  realmSlug: string;
  mfaPolicy: MfaPolicy | string;
  mfaRequiredForRole: boolean;
  hasTotp: boolean;
  hasPasskey: boolean;
  securityScore: number;
  keycloakSynced: boolean;
  sessions: ActiveSessionView[];
  credentials: SecurityCredentialView[];
  enrollPasskeyUrl: string;
  enrollTotpUrl: string;
  accountConsoleUrl: string;
  currentSessionId?: string | null;
}

export interface PublicTenantOption {
  id: string;
  unitCode: string;
  displayName: string;
}

export interface LogoutResponse {
  status?: string;
  ssoLogoutUrl?: string | null;
}

export interface CreateTenantRequest {
  slug?: string;
  displayName: string;
  isolationMode?: IsolationMode;
  initialAdminUsername?: string;
  initialAdminEmail: string;
  initialAdminFullName?: string;
  operationId?: string;
}

export interface UpdateTenantRequest {
  slug?: string;
  displayName?: string;
  legalHold?: boolean;
  expectedVersion: number;
}

export interface DecommissionRequest {
  operationId?: string;
}

export interface TenantApprovalResponse {
  tenant: TenantResponse;
  approvalRequestId: string;
  operationId: string;
  approvalStatus: ApprovalStatus;
  approvalVersion: number;
}

export interface FinalizeDecommissionResponse {
  status: string;
  finalized: boolean;
  tenant: TenantResponse;
}

export interface IpConfigResponse {
  id: string;
  applicationId: string;
  configVersion: number;
  status: IpConfigStatus;
  serviceCidrs: string[];
  egressCidrs: string[];
  port: number;
  healthPath: string | null;
  sharedVipApproved: boolean;
  probeStatus: ProbeStatus;
  probeAttempts: number;
  probeLastError: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface AppResponse {
  id: string;
  tenantId: string;
  appCode: string;
  environment: string;
  clientId: string;
  displayName: string;
  ownerEmail: string;
  fqdn: string;
  redirectUris: string[];
  logoutUri: string | null;
  backchannelLogoutUri: string | null;
  probeExemptNa: boolean;
  secretHandedOff: boolean;
  status: AppStatus;
  vaultSecretPath: string | null;
  version: number;
  tombstoneAt: string | null;
  createdAt: string;
  updatedAt: string;
  activeIpConfig: IpConfigResponse | null;
  stagedIpConfig: IpConfigResponse | null;
  ipConfigs: IpConfigResponse[];
}

export interface RegisterAppRequest {
  tenantId?: string;
  appCode: string;
  environment: string;
  clientId?: string;
  displayName: string;
  ownerEmail: string;
  fqdn: string;
  redirectUris: string[];
  logoutUri?: string;
  backchannelLogoutUri?: string;
  probeExemptNa?: boolean;
  serviceCidrs: string[];
  egressCidrs?: string[];
  port: number;
  healthPath?: string;
  sharedVipApproved?: boolean;
  operationId?: string;
}

export interface VersionRequest {
  expectedVersion: number;
}

export interface IpChangeRequest {
  serviceCidrs: string[];
  egressCidrs?: string[];
  port: number;
  healthPath?: string;
  sharedVipApproved?: boolean;
  expectedVersion: number;
  operationId?: string;
}

export interface OffboardRequest {
  expectedVersion: number;
  operationId?: string;
}

export interface AppApprovalResponse {
  app: AppResponse;
  approvalRequestId: string;
  operationId: string;
  approvalStatus: ApprovalStatus;
  approvalVersion: number;
}

export interface FinalizeOffboardResponse {
  status: string;
  finalized: boolean;
  app: AppResponse;
}

export interface SecretHandoffResult {
  clientId: string;
  clientSecret: string;
  issuer: string;
  redirectUris: string[];
}

export interface UserResponse {
  id: string;
  tenantId: string;
  employeeCode: string;
  issuer: string;
  subject: string;
  email: string;
  fullName: string;
  identitySource: IdentitySource;
  sourceVersion: number;
  status: IdentityStatus;
  legalHold: boolean;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface CreateLocalUserRequest {
  tenantId?: string;
  employeeCode: string;
  email: string;
  firstName: string;
  lastName: string;
}

export interface UpdateUserRequest {
  email?: string;
  firstName?: string;
  lastName?: string;
  legalHold?: boolean;
  expectedVersion?: number;
}

export interface DeleteUserRequest {
  operationId?: string;
}

export interface RevokeSessionsResult {
  status: string;
  identityId: string;
  outboxEventId: string;
}

export interface ResetMfaResult {
  status: string;
  identityId: string;
}

export interface UserApprovalResponse {
  user: UserResponse;
  approvalRequestId: string;
  operationId: string;
  approvalStatus: ApprovalStatus;
  approvalVersion: number;
}

export interface FinalizeUserDeleteResponse {
  status: string;
  finalized: boolean;
  user: UserResponse;
}

export interface HrmReconcileStats {
  totalHrmUsers: number;
  created: number;
  updated: number;
  disabled: number;
  enabled: number;
  unchanged: number;
  linked: number;
  failed: number;
}

export interface TenantHrmConfigView {
  id: string;
  tenantId: string;
  tenantSlug: string | null;
  tenantDisplayName: string | null;
  provider: string;
  baseUrl: string;
  externalTenantSlug: string | null;
  hmacSecretPath: string;
  enabled: boolean;
  reconcileIntervalSeconds: number;
  running: boolean;
  lastSyncAt: string | null;
  lastSyncTrigger: string | null;
  lastSyncOutcome: string;
  lastStats: HrmReconcileStats | null;
  lastError: string | null;
}

export interface UpsertTenantHrmConfigRequest {
  baseUrl: string;
  externalTenantSlug?: string;
  enabled?: boolean;
  reconcileIntervalSeconds?: number;
  rotateSecret?: boolean;
}

export interface UpsertTenantHrmConfigResponse {
  config: TenantHrmConfigView;
  oneTimeHmacSecret: string | null;
}

export interface HrmSyncStatusResponse {
  authoritativeOnly: boolean;
  qsystemEnabled: boolean;
  tenantSlug: string;
  reconcileIntervalMs: number;
  running: boolean;
  lastSyncAt: string | null;
  lastSyncTrigger: string | null;
  lastSyncOutcome: string;
  lastStats: HrmReconcileStats | null;
  lastError: string | null;
  configs?: TenantHrmConfigView[];
}

export interface ApprovalRequestResponse {
  id: string;
  operationId: string;
  actionType: ActionType;
  tenantId: string | null;
  targetId: string | null;
  payloadJson: string;
  status: ApprovalStatus;
  requesterIss: string;
  requesterSub: string;
  approverIss: string | null;
  approverSub: string | null;
  decisionReason: string | null;
  expiresAt: string;
  version: number;
  createdAt: string;
  updatedAt: string;
  targetDisplayName?: string | null;
  targetEmail?: string | null;
  targetEmployeeCode?: string | null;
  tenantSlug?: string | null;
  tenantDisplayName?: string | null;
  requesterDisplayName?: string | null;
  approverDisplayName?: string | null;
  actionImpactSummary?: string | null;
  selfRequest?: boolean;
  canApprove?: boolean;
  canReject?: boolean;
  canWithdraw?: boolean;
}

export interface ApprovalDecisionRequest {
  expectedVersion: number;
  reason?: string;
}

export interface AuditLogResponse {
  id: string;
  correlationId: string | null;
  operationId: string | null;
  actorIss: string;
  actorSub: string;
  tenantId: string | null;
  action: string;
  targetType: string | null;
  targetId: string | null;
  outcome: string;
  detailsJson: string | null;
  createdAt: string;
  actorDisplayName?: string | null;
  tenantSlug?: string | null;
}

export interface DeliveryResponse {
  id: string;
  eventId: string;
  applicationId: string;
  status: string;
  ackedAt: string | null;
  attempts: number;
  createdAt: string;
  updatedAt: string;
  targetAppName?: string | null;
}

export interface OutboxEventResponse {
  id: string;
  eventId: string;
  tenantId: string;
  tenantSlug: string;
  issuer: string;
  subject: string;
  eventType: string;
  eventVersion: number;
  payloadJson: string;
  status: string;
  attempts: number;
  nextRetryAt: string | null;
  createdAt: string;
  updatedAt: string;
  deliveries: DeliveryResponse[];
}

export type GovernanceMode = "NO_APPS" | "SINGLE_APP_OWNER" | "MULTI_APP_DELEGATED";

export interface CatalogFeature {
  code: string;
  name: string;
}

export interface CatalogModule {
  code: string;
  name: string;
  core: boolean;
  features: CatalogFeature[];
}

export interface ProductCatalogResponse {
  productCode: string;
  displayName: string;
  description: string | null;
  modules: CatalogModule[];
  active: boolean;
  updatedAt: string;
}

export interface CompanyOwnerSummary {
  bindingId: string;
  identityId: string | null;
  employeeCode: string | null;
  issuer: string;
  subject: string;
  email: string;
  fullName: string;
  primaryOwner: boolean;
  tempPasswordPending?: boolean;
}

export interface AppAdminAssignment {
  identityId: string | null;
  employeeCode: string | null;
  issuer: string;
  subject: string;
  email: string;
  fullName: string;
  autoInherited: boolean;
  implicitSingleAppOwner: boolean;
}

export interface TenantProductEntitlementView {
  productCode: string;
  displayName: string;
  enabled: boolean;
  enabledModules: string[];
  enabledFeatures: string[];
  appAdmins: AppAdminAssignment[];
  version: number;
  updatedAt: string;
}

export interface UserEffectiveGrantView {
  productCode: string;
  appRole: string;
  active: boolean;
  grantedModules: string[];
  grantedFeatures: string[];
  effectiveModules: string[];
  effectiveFeatures: string[];
  isAppAdmin: boolean;
  updatedAt: string;
}

export interface EmployeeGovernanceView {
  identityId: string;
  employeeCode: string;
  issuer: string;
  subject: string;
  email: string;
  fullName: string;
  status: IdentityStatus;
  companyOwner: boolean;
  adminOfProducts: string[];
  grants: UserEffectiveGrantView[];
  tempPasswordPending?: boolean;
  globalAdmin?: boolean;
}

export interface CommercialProfileSummary {
  commercialStatus: "ACTIVE" | "GRACE_PERIOD" | "READ_ONLY";
  seatLimit: number | null;
  activeSeats: number;
  seatWarning: boolean;
  expiresAt: string | null;
  gracePeriodDays: number;
  graceEndsAt: string | null;
  allowedEmailDomains: string[];
  logoUrl: string | null;
  primaryColor: string | null;
  mfaPolicy?: MfaPolicy;
}

export interface UpdateCommercialProfileRequest {
  seatLimit: number | null;
  expiresAt: string | null;
  gracePeriodDays: number;
  allowedEmailDomains: string[];
  logoUrl: string | null;
  primaryColor: string | null;
}

export interface AccessRequestView {
  id: string;
  tenantId: string;
  tenantSlug: string;
  requestScope: "USER_FEATURE_ACCESS" | "TENANT_PACKAGE_UPGRADE";
  requesterIdentityId: string | null;
  requesterEmail: string;
  requesterName: string | null;
  productCode: string;
  moduleCode: string | null;
  featureCode: string | null;
  reason: string | null;
  status: "PENDING" | "APPROVED" | "REJECTED";
  decidedBySub: string | null;
  decisionNote: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface TenantGovernanceOverview {
  tenantId: string;
  tenantSlug: string;
  tenantDisplayName: string;
  governanceMode: GovernanceMode;
  activeProductCount: number;
  canDelegateAppAdmins: boolean;
  commercial?: CommercialProfileSummary;
  companyOwner: CompanyOwnerSummary | null;
  entitlements: TenantProductEntitlementView[];
  employees: EmployeeGovernanceView[];
}

export interface UpsertTenantEntitlementRequest {
  productCode?: string;
  enabled: boolean;
  enabledModules: string[];
  enabledFeatures: string[];
}

export interface ProvisionCompanyOwnerRequest {
  employeeCode: string;
  email: string;
  firstName: string;
  lastName: string;
  initialEntitlements?: UpsertTenantEntitlementRequest[];
  temporaryPassword?: string;
}

export interface CreateCoreHrmEmployeeRequest {
  employeeCode: string;
  email: string;
  firstName: string;
  lastName: string;
  initialGrants?: UpsertUserGrantRequest[];
  temporaryPassword?: string;
}

export interface UpsertUserGrantRequest {
  productCode: string;
  appRole: string;
  active: boolean;
  grantedModules: string[];
  grantedFeatures: string[];
}

export interface SiloDeploymentView {
  id: string;
  tenantId: string;
  tenantSlug: string;
  productCode: string;
  publicDomain: string;
  apiBaseUrl: string;
  oidcClientId: string;
  oidcAppId: string | null;
  status: string;
  healthStatus: "HEALTHY" | "UNREACHABLE" | "UNKNOWN" | string;
  lastProbeAt: string | null;
  lastProbeLatencyMs: number | null;
  lastProbeSummary: string | null;
  lastPushAt: string | null;
  lastPushStatus: string | null;
  updatedAt: string;
}

export interface BootstrapSiloRequest {
  productCode?: string;
  publicDomain?: string;
  apiBaseUrl?: string;
  reconcileIntervalSeconds?: number;
  rotateHmacSecret?: boolean;
  adminEmail?: string;
  adminName?: string;
}

export interface SiloBootstrapResult {
  deployment: SiloDeploymentView;
  provisionCommand: string;
  oneTimeHmacSecret: string | null;
  hmacSecretPath: string;
}

export interface SiloPushResult {
  pushed: boolean;
  tenantSlug: string;
  pushedAt: string | null;
  detail: string;
}
