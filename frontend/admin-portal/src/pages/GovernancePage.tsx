import { type FormEvent, useCallback, useEffect, useMemo, useState } from "react";
import { ApiError, StepUpRequiredError, apiClient } from "../api/client";
import type {
  AccessRequestView,
  AdminMeResponse,
  EmployeeGovernanceView,
  MfaPolicy,
  ProductCatalogResponse,
  TenantGovernanceOverview,
  TenantResponse,
  UpdateTenantBrandingRequest
} from "../api/types";
import { ModalDialog } from "../components/ModalDialog";
import { QtsBrandMark } from "../components/QtsBrandMark";
import { messages, type Locale } from "../i18n/messages";
import { hexContrastOnWhite, isSafeLogoUrl } from "../utils/wcag";

interface GovernancePageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

const APP_ROLE_OPTIONS = [
  "EMPLOYEE",
  "MANAGER",
  "HR",
  "ACCOUNTANT",
  "WAREHOUSE",
  "BUYER",
  "ASSET_MANAGER",
  "MARKETER",
  "DIRECTOR"
] as const;

export function GovernancePage({ locale, currentUser }: GovernancePageProps) {
  const m = messages[locale];
  const isGlobalAdmin = currentUser?.role === "GLOBAL_ADMIN";
  const canManageCompany =
    currentUser?.role === "GLOBAL_ADMIN" || currentUser?.role === "TENANT_ADMIN";

  const [tenants, setTenants] = useState<TenantResponse[]>([]);
  const [selectedTenantId, setSelectedTenantId] = useState<string>(currentUser?.tenantId ?? "");
  const [catalog, setCatalog] = useState<ProductCatalogResponse[]>([]);
  const [overview, setOverview] = useState<TenantGovernanceOverview | null>(null);
  const [accessRequests, setAccessRequests] = useState<AccessRequestView[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  // QTS-First Co-branding & Risk-based MFA Policy modal (Global Admin & Company Owner)
  const [brandModalOpen, setBrandModalOpen] = useState(false);
  const [brandLogoUrl, setBrandLogoUrl] = useState("");
  const [brandPrimaryColor, setBrandPrimaryColor] = useState("#1d4ed8");
  const [brandMfaPolicy, setBrandMfaPolicy] = useState<MfaPolicy>("RISK_BASED");
  const [brandMfaPolicyKnown, setBrandMfaPolicyKnown] = useState(false);
  const [brandMfaPolicyDirty, setBrandMfaPolicyDirty] = useState(false);

  // Commercial & White-Label Branding modal (Global Admin)
  const [commModalOpen, setCommModalOpen] = useState(false);
  const [commSeatLimit, setCommSeatLimit] = useState("");
  const [commExpiresAt, setCommExpiresAt] = useState("");
  const [commGraceDays, setCommGraceDays] = useState("7");
  const [commDomains, setCommDomains] = useState("");
  const [commLogoUrl, setCommLogoUrl] = useState("");
  const [commPrimaryColor, setCommPrimaryColor] = useState("");

  // Provision Company Owner modal
  const [ownerModalOpen, setOwnerModalOpen] = useState(false);
  const [ownerCode, setOwnerCode] = useState("OWNER-001");
  const [ownerEmail, setOwnerEmail] = useState("");
  const [ownerFirstName, setOwnerFirstName] = useState("");
  const [ownerLastName, setOwnerLastName] = useState("");
  const [ownerTempPassword, setOwnerTempPassword] = useState("");

  // In-memory map of temporary passwords just created in this admin tab (keyed by lowercased email).
  // Automatically hidden once the account's tempPasswordPending becomes false after first sign-in.
  const [sessionTempPasswords, setSessionTempPasswords] = useState<Record<string, string>>({});

  // Global Admin: Configure Product Entitlement modal
  const [configProduct, setConfigProduct] = useState<ProductCatalogResponse | null>(null);
  const [cfgEnabled, setCfgEnabled] = useState(true);
  const [cfgModules, setCfgModules] = useState<string[]>([]);
  const [cfgFeatures, setCfgFeatures] = useState<string[]>([]);

  // Company Owner: Delegate App Admins modal
  const [delegateProductCode, setDelegateProductCode] = useState<string | null>(null);
  const [selectedAdminIds, setSelectedAdminIds] = useState<string[]>([]);

  // Core HRM: Add Employee modal
  const [addEmpOpen, setAddEmpOpen] = useState(false);
  const [empCode, setEmpCode] = useState("");
  const [empEmail, setEmpEmail] = useState("");
  const [empFirstName, setEmpFirstName] = useState("");
  const [empLastName, setEmpLastName] = useState("");
  const [empTempPassword, setEmpTempPassword] = useState("");

  // Core HRM: Set/Reset Temporary Password modal (existing Company Owner or Employee)
  const [tempPwdTarget, setTempPwdTarget] = useState<{
    identityId: string;
    fullName: string;
    email: string;
    employeeCode?: string | null;
  } | null>(null);
  const [resetTempPassword, setResetTempPassword] = useState("");
  const [tempPwdModalError, setTempPwdModalError] = useState<string | null>(null);

  // Core HRM: Manage Employee App Grants modal
  const [grantEmployee, setGrantEmployee] = useState<EmployeeGovernanceView | null>(null);
  const [grantProductCode, setGrantProductCode] = useState("");
  const [grantAppRole, setGrantAppRole] = useState("EMPLOYEE");
  const [grantActive, setGrantActive] = useState(true);
  const [grantModules, setGrantModules] = useState<string[]>([]);
  const [grantFeatures, setGrantFeatures] = useState<string[]>([]);

  const loadBootstrap = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [catList, tenantList] = await Promise.all([
        apiClient.listProductCatalog(),
        isGlobalAdmin ? apiClient.listTenants() : Promise.resolve<TenantResponse[]>([])
      ]);
      setCatalog(catList);
      setTenants(tenantList);

      const activeTenants = tenantList.filter((t) => t.status === "ACTIVE");
      const targetId =
        currentUser?.tenantId ||
        activeTenants[0]?.id ||
        tenantList[0]?.id ||
        "";
      setSelectedTenantId(targetId);
      if (targetId) {
        const [ov, reqs] = await Promise.all([
          apiClient.getTenantGovernance(targetId),
          apiClient.listAccessRequests(targetId).catch(() => [] as AccessRequestView[])
        ]);
        setOverview(ov);
        setAccessRequests(reqs);
      } else {
        setOverview(null);
        setAccessRequests([]);
      }
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setLoading(false);
    }
  }, [currentUser?.tenantId, isGlobalAdmin]);

  const reloadOverview = useCallback(
    async (tenantId: string) => {
      if (!tenantId) {
        setOverview(null);
        return;
      }
      setLoading(true);
      setError(null);
      try {
        const [ov, reqs] = await Promise.all([
          apiClient.getTenantGovernance(tenantId),
          apiClient.listAccessRequests(tenantId).catch(() => [] as AccessRequestView[])
        ]);
        setOverview(ov);
        setAccessRequests(reqs);
      } catch (err) {
        if (!(err instanceof StepUpRequiredError)) {
          setError(err instanceof ApiError ? err.message : String(err));
        }
      } finally {
        setLoading(false);
      }
    },
    []
  );

  useEffect(() => {
    void loadBootstrap();
  }, [loadBootstrap]);

  const entitlementByProduct = useMemo(() => {
    const map = new Map<string, TenantGovernanceOverview["entitlements"][number]>();
    for (const ent of overview?.entitlements ?? []) {
      map.set(ent.productCode, ent);
    }
    return map;
  }, [overview]);

  const entitledProducts = useMemo(
    () => (overview?.entitlements ?? []).filter((e) => e.enabled),
    [overview]
  );

  function openConfigureProduct(product: ProductCatalogResponse) {
    const existing = entitlementByProduct.get(product.productCode);
    setConfigProduct(product);
    if (existing) {
      setCfgEnabled(existing.enabled);
      setCfgModules([...existing.enabledModules]);
      setCfgFeatures([...existing.enabledFeatures]);
    } else {
      const allMods = product.modules.map((mod) => mod.code);
      const allFeats = product.modules.flatMap((mod) => mod.features.map((f) => f.code));
      setCfgEnabled(true);
      setCfgModules(allMods);
      setCfgFeatures(allFeats);
    }
    setError(null);
    setNotice(null);
  }

  function toggleConfigModule(modCode: string, featureCodes: string[]) {
    const has = cfgModules.includes(modCode);
    if (has) {
      setCfgModules((prev) => prev.filter((c) => c !== modCode));
      setCfgFeatures((fPrev) => fPrev.filter((f) => !featureCodes.includes(f)));
    } else {
      setCfgModules((prev) => (prev.includes(modCode) ? prev : [...prev, modCode]));
      setCfgFeatures((fPrev) => Array.from(new Set([...fPrev, ...featureCodes])));
    }
  }

  function toggleConfigFeature(modCode: string, featCode: string) {
    const has = cfgFeatures.includes(featCode);
    if (has) {
      setCfgFeatures((prev) => prev.filter((f) => f !== featCode));
    } else {
      setCfgFeatures((prev) => (prev.includes(featCode) ? prev : [...prev, featCode]));
      setCfgModules((mPrev) => (mPrev.includes(modCode) ? mPrev : [...mPrev, modCode]));
    }
  }

  async function handleSaveEntitlement(e: FormEvent) {
    e.preventDefault();
    if (!configProduct || !selectedTenantId) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.upsertTenantEntitlement(
        selectedTenantId,
        configProduct.productCode,
        {
          productCode: configProduct.productCode,
          enabled: cfgEnabled,
          enabledModules: cfgEnabled ? cfgModules : [],
          enabledFeatures: cfgEnabled ? cfgFeatures : []
        }
      );
      setOverview(updated);
      setConfigProduct(null);
      setNotice(m.governance.savedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  function generateTempPassword(): string {
    const upper = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    const lower = "abcdefghijkmnopqrstuvwxyz";
    const digits = "23456789";
    const symbols = "@#$%^&*!";
    const all = upper + lower + digits + symbols;
    const pick = (chars: string, seed: number) => chars[seed % chars.length];
    const buf = new Uint32Array(14);
    if (typeof crypto !== "undefined" && crypto.getRandomValues) {
      crypto.getRandomValues(buf);
    } else {
      for (let i = 0; i < buf.length; i++) buf[i] = Math.floor(Math.random() * 100000);
    }
    const chars = [
      pick(upper, buf[0]),
      pick(lower, buf[1]),
      pick(digits, buf[2]),
      pick(symbols, buf[3]),
      ...Array.from(buf.slice(4), (v) => pick(all, v))
    ];
    return chars.join("");
  }

  function isValidTempPasswordPolicy(pwd: string): boolean {
    return (
      pwd.length >= 12 &&
      /[A-Z]/.test(pwd) &&
      /[a-z]/.test(pwd) &&
      /[0-9]/.test(pwd) &&
      /[^A-Za-z0-9]/.test(pwd)
    );
  }

  function tempPasswordPolicyError(): string {
    return locale === "vi"
      ? "Mật khẩu tạm phải tối thiểu 12 ký tự, gồm chữ hoa, chữ thường, chữ số và ký tự đặc biệt."
      : "Temporary password must be at least 12 characters and include uppercase, lowercase, digit, and special character.";
  }

  function openTempPasswordModal(target: {
    identityId: string;
    fullName: string;
    email: string;
    employeeCode?: string | null;
  }) {
    setTempPwdTarget(target);
    setResetTempPassword(generateTempPassword());
    setTempPwdModalError(null);
    setError(null);
    setNotice(null);
  }

  async function handleSetTempPassword(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId || !tempPwdTarget) return;
    const trimmed = resetTempPassword.trim();
    if (!isValidTempPasswordPolicy(trimmed)) {
      setTempPwdModalError(tempPasswordPolicyError());
      return;
    }
    setBusy(true);
    setTempPwdModalError(null);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.setEmployeeTemporaryPassword(
        selectedTenantId,
        tempPwdTarget.identityId,
        trimmed
      );
      setOverview(updated);
      setSessionTempPasswords((prev) => ({
        ...prev,
        [tempPwdTarget.email.toLowerCase()]: trimmed
      }));
      const targetEmail = tempPwdTarget.email;
      setTempPwdTarget(null);
      setResetTempPassword("");
      setNotice(
        locale === "vi"
          ? `Đã đặt mật khẩu tạm cho ${targetEmail}: ${trimmed} (tự ẩn sau khi đăng nhập và đổi mật khẩu lần đầu).`
          : `Temporary password set for ${targetEmail}: ${trimmed} (hides after first sign-in and password change).`
      );
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setTempPwdModalError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  async function handleProvisionOwner(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId) return;
    const trimmedEmail = ownerEmail.trim();
    const trimmedTempPwd = ownerTempPassword.trim();
    if (trimmedTempPwd && !isValidTempPasswordPolicy(trimmedTempPwd)) {
      setError(tempPasswordPolicyError());
      return;
    }
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.provisionCompanyOwner(selectedTenantId, {
        employeeCode: ownerCode.trim(),
        email: trimmedEmail,
        firstName: ownerFirstName.trim(),
        lastName: ownerLastName.trim(),
        temporaryPassword: trimmedTempPwd || undefined
      });
      setOverview(updated);
      if (trimmedTempPwd) {
        setSessionTempPasswords((prev) => ({
          ...prev,
          [trimmedEmail.toLowerCase()]: trimmedTempPwd
        }));
      }
      setOwnerModalOpen(false);
      setOwnerEmail("");
      setOwnerFirstName("");
      setOwnerLastName("");
      setOwnerTempPassword("");
      setNotice(
        trimmedTempPwd
          ? locale === "vi"
            ? `${m.governance.ownerProvisionedSuccess} Mật khẩu tạm: ${trimmedTempPwd} (sẽ tự ẩn sau khi tài khoản đăng nhập lần đầu).`
            : `${m.governance.ownerProvisionedSuccess} Temporary password: ${trimmedTempPwd} (hides after first login).`
          : m.governance.ownerProvisionedSuccess
      );
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  function openDelegateAdmins(productCode: string) {
    const ent = entitlementByProduct.get(productCode);
    setDelegateProductCode(productCode);
    setSelectedAdminIds(
      (ent?.appAdmins ?? [])
        .map((a) => a.identityId)
        .filter((id): id is string => typeof id === "string" && id.length > 0)
    );
    setError(null);
    setNotice(null);
  }

  async function handleSaveAppAdmins(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId || !delegateProductCode) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.setProductAppAdmins(
        selectedTenantId,
        delegateProductCode,
        selectedAdminIds
      );
      setOverview(updated);
      setDelegateProductCode(null);
      setNotice(m.governance.savedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  async function handleAddEmployee(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId) return;
    const trimmedEmail = empEmail.trim();
    const trimmedTempPwd = empTempPassword.trim();
    if (trimmedTempPwd && !isValidTempPasswordPolicy(trimmedTempPwd)) {
      setError(tempPasswordPolicyError());
      return;
    }
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await apiClient.createCoreHrmEmployee(selectedTenantId, {
        employeeCode: empCode.trim(),
        email: trimmedEmail,
        firstName: empFirstName.trim(),
        lastName: empLastName.trim(),
        temporaryPassword: trimmedTempPwd || undefined
      });
      if (trimmedTempPwd) {
        setSessionTempPasswords((prev) => ({
          ...prev,
          [trimmedEmail.toLowerCase()]: trimmedTempPwd
        }));
      }
      setAddEmpOpen(false);
      setEmpCode("");
      setEmpEmail("");
      setEmpFirstName("");
      setEmpLastName("");
      setEmpTempPassword("");
      await reloadOverview(selectedTenantId);
      setNotice(
        trimmedTempPwd
          ? locale === "vi"
            ? `${m.governance.employeeCreatedSuccess} Mật khẩu tạm: ${trimmedTempPwd} (sẽ tự ẩn sau khi tài khoản đăng nhập lần đầu).`
            : `${m.governance.employeeCreatedSuccess} Temporary password: ${trimmedTempPwd} (hides after first login).`
          : m.governance.employeeCreatedSuccess
      );
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  function loadGrantStateForProduct(emp: EmployeeGovernanceView, prodCode: string) {
    setGrantProductCode(prodCode);
    const existing = emp.grants.find((g) => g.productCode === prodCode);
    if (existing) {
      setGrantAppRole(existing.appRole || "EMPLOYEE");
      setGrantActive(existing.active);
      setGrantModules([...existing.effectiveModules]);
      setGrantFeatures([...existing.effectiveFeatures]);
    } else {
      const ent = entitlementByProduct.get(prodCode);
      setGrantAppRole("EMPLOYEE");
      setGrantActive(true);
      setGrantModules(ent ? [...ent.enabledModules] : []);
      setGrantFeatures(ent ? [...ent.enabledFeatures] : []);
    }
  }

  function openGrantModal(emp: EmployeeGovernanceView) {
    setGrantEmployee(emp);
    const firstProd = entitledProducts[0]?.productCode ?? "";
    if (firstProd) {
      loadGrantStateForProduct(emp, firstProd);
    } else {
      setGrantProductCode("");
      setGrantModules([]);
      setGrantFeatures([]);
    }
    setError(null);
    setNotice(null);
  }

  async function handleSaveUserGrant(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId || !grantEmployee || !grantProductCode) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await apiClient.upsertUserAppGrant(
        selectedTenantId,
        grantEmployee.identityId,
        {
          productCode: grantProductCode,
          appRole: grantAppRole,
          active: grantActive,
          grantedModules: grantActive ? grantModules : [],
          grantedFeatures: grantActive ? grantFeatures : []
        }
      );
      setOverview(updated);
      setGrantEmployee(null);
      setNotice(m.governance.savedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  const activeGrantProductCatalog = catalog.find((c) => c.productCode === grantProductCode) ?? null;
  const activeGrantCeiling = entitlementByProduct.get(grantProductCode) ?? null;

  function openBrandMfaModal() {
    const c = overview?.commercial;
    const matchedTenant = tenants.find((t) => t.id === selectedTenantId);
    const knownPolicy =
      (matchedTenant?.mfaPolicy as MfaPolicy | undefined) ?? c?.mfaPolicy;
    setBrandLogoUrl(matchedTenant?.logoUrl ?? c?.logoUrl ?? "");
    setBrandPrimaryColor(matchedTenant?.primaryColor ?? c?.primaryColor ?? "#1d4ed8");
    setBrandMfaPolicy(knownPolicy ?? "RISK_BASED");
    setBrandMfaPolicyKnown(Boolean(knownPolicy));
    setBrandMfaPolicyDirty(false);
    setBrandModalOpen(true);
  }

  async function handleSaveBrandMfa(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const payload: UpdateTenantBrandingRequest = {
        logoUrl: brandLogoUrl.trim() || null,
        primaryColor: brandPrimaryColor.trim() || null
      };
      const updatedTenant = await apiClient.updateTenantBranding(selectedTenantId, payload);
      setTenants((prev) => prev.map((t) => (t.id === updatedTenant.id ? updatedTenant : t)));
      await reloadOverview(selectedTenantId);
      setBrandModalOpen(false);
      setNotice(
        locale === "vi"
          ? "Đã cập nhật nhận diện thương hiệu QTS Co-brand."
          : "Enterprise QTS Co-branding updated."
      );
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  async function handleSaveMfaPolicy() {
    if (!selectedTenantId) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const updatedTenant = await apiClient.updateTenantMfaPolicy(selectedTenantId, brandMfaPolicy);
      setTenants((prev) => prev.map((t) => (t.id === updatedTenant.id ? updatedTenant : t)));
      await reloadOverview(selectedTenantId);
      setBrandMfaPolicyDirty(false);
      setBrandModalOpen(false);
      setNotice(
        locale === "vi"
          ? "Đã cập nhật chính sách MFA doanh nghiệp (quản trị viên luôn duy trì mức MFA tối thiểu)."
          : "Enterprise MFA policy updated (administrators always maintain minimum MFA enforcement)."
      );
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  function openCommercialModal() {
    const c = overview?.commercial;
    setCommSeatLimit(c?.seatLimit != null ? String(c.seatLimit) : "");
    setCommExpiresAt(c?.expiresAt ? c.expiresAt.slice(0, 10) : "");
    setCommGraceDays(String(c?.gracePeriodDays ?? 7));
    setCommDomains((c?.allowedEmailDomains ?? []).join(", "));
    setCommLogoUrl(c?.logoUrl ?? "");
    setCommPrimaryColor(c?.primaryColor ?? "");
    setCommModalOpen(true);
  }

  async function handleSaveCommercial(e: FormEvent) {
    e.preventDefault();
    if (!selectedTenantId) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const seatNum = commSeatLimit.trim() ? Number(commSeatLimit.trim()) : null;
      const expiresIso = commExpiresAt.trim() ? new Date(`${commExpiresAt.trim()}T23:59:59Z`).toISOString() : null;
      const domains = commDomains
        .split(",")
        .map((d) => d.trim().toLowerCase())
        .filter(Boolean);
      const updated = await apiClient.updateCommercialProfile(selectedTenantId, {
        seatLimit: seatNum && Number.isFinite(seatNum) ? seatNum : null,
        expiresAt: expiresIso,
        gracePeriodDays: Math.max(1, Number(commGraceDays) || 7),
        allowedEmailDomains: domains,
        logoUrl: commLogoUrl.trim() || null,
        primaryColor: commPrimaryColor.trim() || null
      });
      setOverview(updated);
      setCommModalOpen(false);
      setNotice(m.governance.savedSuccess);
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  async function handleDecideAccessRequest(id: string, approve: boolean) {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await apiClient.decideAccessRequest(id, approve);
      await reloadOverview(selectedTenantId);
      setNotice(
        approve
          ? locale === "vi"
            ? "Đã duyệt và mở quyền tự động cho yêu cầu."
            : "Approved and applied access grant automatically."
          : locale === "vi"
            ? "Đã từ chối yêu cầu mở quyền."
            : "Access request rejected."
      );
    } catch (err) {
      if (!(err instanceof StepUpRequiredError)) {
        setError(err instanceof ApiError ? err.message : String(err));
      }
    } finally {
      setBusy(false);
    }
  }

  const pendingAccessRequests = (accessRequests ?? []).filter((r) => r.status === "PENDING");
  const overviewEmployees = overview?.employees ?? [];

  return (
    <section data-testid="governance-page" className="wm-enter space-y-5 sm:space-y-6">
      <div className="flex flex-col gap-3 border-b border-[var(--border-subtle)] pb-4 sm:flex-row sm:flex-wrap sm:items-end sm:justify-between sm:pb-5">
        <div className="min-w-0">
          <h1 className="m-0 text-xl font-semibold tracking-tight text-[var(--text-primary)] sm:text-2xl">
            {m.governance.title}
          </h1>
          <p className="mt-1 mb-0 max-w-[70ch] text-sm text-[var(--text-secondary)]">
            {m.governance.subtitle}
          </p>
        </div>
        <div className="flex flex-col gap-2 sm:flex-row sm:flex-wrap sm:items-center">
          {isGlobalAdmin && tenants.length > 0 && (
            <label className="flex flex-col gap-1 text-xs text-[var(--text-secondary)] sm:flex-row sm:items-center sm:gap-2">
              <span className="shrink-0">{m.governance.selectTenant}</span>
              <select
                data-testid="governance-tenant-select"
                value={selectedTenantId}
                onChange={(e) => {
                  const next = e.target.value;
                  setSelectedTenantId(next);
                  void reloadOverview(next);
                }}
                className="wm-input h-10 w-full sm:h-9 sm:w-auto sm:min-w-[200px] text-sm"
              >
                {tenants.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.displayName} ({t.slug})
                  </option>
                ))}
              </select>
            </label>
          )}
          <button
            type="button"
            onClick={() => void reloadOverview(selectedTenantId)}
            disabled={loading || !selectedTenantId}
            className="wm-btn-secondary h-10 w-full sm:h-9 sm:w-auto px-3.5 text-xs"
          >
            {m.common.refresh}
          </button>
        </div>
      </div>

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}
      {notice && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {notice}
        </div>
      )}

      {loading && !overview ? (
        <div className="space-y-3">
          <div className="wm-skeleton h-24 w-full" />
          <div className="wm-skeleton h-52 w-full" />
        </div>
      ) : !overview ? (
        <div className="wm-card p-6 text-sm text-[var(--text-secondary)]">{m.common.noData}</div>
      ) : (
        <>
          {/* Commercial Guardrails & White-Label Banner */}
          {overview.commercial && (
            <div
              data-testid="commercial-guardrails-card"
              className="wm-card p-5 flex flex-wrap items-center justify-between gap-4"
            >
              <div className="space-y-1.5 min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <span
                    className={
                      overview.commercial.commercialStatus === "READ_ONLY"
                        ? "wm-badge wm-badge-red"
                        : overview.commercial.commercialStatus === "GRACE_PERIOD"
                          ? "wm-badge wm-badge-amber"
                          : "wm-badge wm-badge-green"
                    }
                  >
                    {overview.commercial.commercialStatus === "READ_ONLY"
                      ? locale === "vi"
                        ? "Hết hạn — Chế độ Chỉ đọc (Read-Only)"
                        : "Expired — Read-Only Mode"
                      : overview.commercial.commercialStatus === "GRACE_PERIOD"
                        ? locale === "vi"
                          ? `Đang trong thời gian ân hạn (${overview.commercial.gracePeriodDays} ngày)`
                          : `In Grace Period (${overview.commercial.gracePeriodDays}d)`
                        : locale === "vi"
                          ? "Gói đang hoạt động"
                          : "Subscription Active"}
                  </span>
                  <span className="text-xs font-mono text-[var(--text-secondary)]">
                    {locale === "vi" ? "Nhân sự:" : "Seats:"}{" "}
                    <strong>
                      {overview.commercial.activeSeats}
                      {overview.commercial.seatLimit ? ` / ${overview.commercial.seatLimit}` : " (∞)"}
                    </strong>
                  </span>
                  {overview.commercial.seatWarning && (
                    <span className="wm-badge wm-badge-amber text-[11px]">
                      {locale === "vi" ? "Sắp chạm trần nhân sự (≥85%)" : "Near seat limit (≥85%)"}
                    </span>
                  )}
                </div>
                <div className="flex flex-wrap items-center gap-3 text-xs text-[var(--text-secondary)]">
                  <span>
                    {locale === "vi" ? "Tên miền email:" : "Email domains:"}{" "}
                    <strong className="font-mono text-[var(--text-primary)]">
                      {overview.commercial.allowedEmailDomains.length > 0
                        ? overview.commercial.allowedEmailDomains.join(", ")
                        : locale === "vi"
                          ? "Không giới hạn"
                          : "Any"}
                    </strong>
                  </span>
                  {overview.commercial.expiresAt && (
                    <span>
                      · {locale === "vi" ? "Hết hạn:" : "Expires:"}{" "}
                      <strong className="font-mono text-[var(--text-primary)]">
                        {overview.commercial.expiresAt.slice(0, 10)}
                      </strong>
                    </span>
                  )}
                </div>
              </div>
              <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto shrink-0">
                {canManageCompany && (
                  <button
                    type="button"
                    data-testid="configure-brand-mfa-btn"
                    onClick={openBrandMfaModal}
                    className="wm-btn-secondary flex-1 sm:flex-none sm:h-8 px-3 text-xs shrink-0"
                  >
                    {locale === "vi" ? "Thương hiệu & MFA" : "Co-brand & MFA"}
                  </button>
                )}
                {isGlobalAdmin && (
                  <button
                    type="button"
                    data-testid="configure-commercial-btn"
                    onClick={openCommercialModal}
                    className="wm-btn-secondary flex-1 sm:flex-none sm:h-8 px-3 text-xs shrink-0"
                  >
                    {locale === "vi" ? "Gói thương mại" : "Commercial Limits"}
                  </button>
                )}
              </div>
            </div>
          )}

          {/* Pending Guided Access Requests Queue */}
          {pendingAccessRequests.length > 0 && (
            <div data-testid="access-requests-card" className="wm-card overflow-hidden">
              <div className="border-b border-[var(--border-subtle)] px-5 py-3.5">
                <h2 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                  {locale === "vi"
                    ? `Yêu cầu mở quyền chờ duyệt (${pendingAccessRequests.length})`
                    : `Pending Access Requests (${pendingAccessRequests.length})`}
                </h2>
              </div>
              <div className="divide-y divide-[var(--border-subtle)]">
                {pendingAccessRequests.map((req) => (
                  <div
                    key={req.id}
                    data-testid={`access-request-row-${req.id}`}
                    className="flex flex-wrap items-center justify-between gap-3 px-5 py-3.5 text-sm"
                  >
                    <div className="min-w-0 space-y-0.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium text-[var(--text-primary)]">
                          {req.requesterName || req.requesterEmail}
                        </span>
                        <span className="wm-badge wm-badge-blue text-[11px]">
                          {req.requestScope === "TENANT_PACKAGE_UPGRADE"
                            ? locale === "vi"
                              ? "Nâng cấp gói"
                              : "Package Upgrade"
                            : locale === "vi"
                              ? "Mở quyền nhân sự"
                              : "Employee Access"}
                        </span>
                        <span className="font-mono text-xs text-[var(--text-secondary)]">
                          {req.productCode}
                          {req.moduleCode ? ` · ${req.moduleCode}` : ""}
                          {req.featureCode ? ` · ${req.featureCode}` : ""}
                        </span>
                      </div>
                      {req.reason && (
                        <p className="m-0 text-xs text-[var(--text-secondary)]">{req.reason}</p>
                      )}
                    </div>
                    <div className="grid grid-cols-2 gap-2 w-full sm:flex sm:w-auto sm:items-center shrink-0">
                      <button
                        type="button"
                        disabled={busy}
                        data-testid={`approve-access-req-${req.id}`}
                        onClick={() => void handleDecideAccessRequest(req.id, true)}
                        className="wm-btn-primary w-full sm:w-auto sm:h-8 px-3 text-xs"
                      >
                        {locale === "vi" ? "Duyệt & Mở quyền" : "Approve & Grant"}
                      </button>
                      <button
                        type="button"
                        disabled={busy}
                        data-testid={`reject-access-req-${req.id}`}
                        onClick={() => void handleDecideAccessRequest(req.id, false)}
                        className="wm-btn-secondary w-full sm:w-auto sm:h-8 px-3 text-xs"
                      >
                        {locale === "vi" ? "Từ chối" : "Reject"}
                      </button>
                    </div>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Mode & Company Owner Summary Banner */}
          <div className="grid gap-4 lg:grid-cols-3">
            <div
              data-testid="governance-mode-card"
              className="wm-card lg:col-span-2 p-5 space-y-2"
            >
              <div className="flex flex-wrap items-center gap-2">
                <span
                  data-testid="governance-mode-badge"
                  className={
                    overview.governanceMode === "MULTI_APP_DELEGATED"
                      ? "wm-badge wm-badge-blue"
                      : overview.governanceMode === "SINGLE_APP_OWNER"
                        ? "wm-badge wm-badge-green"
                        : "wm-badge wm-badge-neutral"
                  }
                >
                  {overview.governanceMode === "MULTI_APP_DELEGATED"
                    ? m.governance.modeMultiApp
                    : overview.governanceMode === "SINGLE_APP_OWNER"
                      ? m.governance.modeSingleApp
                      : m.governance.modeNoApps}
                </span>
                <span className="text-xs font-mono text-[var(--text-muted)]">
                  {overview.tenantSlug} · {overview.activeProductCount} app(s)
                </span>
              </div>
              <p className="m-0 text-sm leading-relaxed text-[var(--text-secondary)]">
                {overview.governanceMode === "MULTI_APP_DELEGATED"
                  ? m.governance.modeMultiAppDesc
                  : m.governance.modeSingleAppDesc}
              </p>
            </div>

            <div data-testid="company-owner-card" className="wm-card p-5 flex flex-col justify-between gap-3">
              <div>
                <div className="text-xs font-medium uppercase tracking-wide text-[var(--text-muted)]">
                  {m.governance.ownerSectionTitle}
                </div>
                {overview.companyOwner ? (
                  <div className="mt-2 space-y-0.5">
                    <div className="text-sm font-semibold text-[var(--text-primary)]">
                      {overview.companyOwner.fullName}
                    </div>
                    <div className="text-xs text-[var(--text-secondary)]">
                      {overview.companyOwner.email}
                    </div>
                    {overview.companyOwner.employeeCode && (
                      <div className="text-xs font-mono text-[var(--text-muted)]">
                        {overview.companyOwner.employeeCode}
                      </div>
                    )}
                    {overview.companyOwner.tempPasswordPending && (
                      <div
                        data-testid="owner-temp-password-line"
                        className="mt-1.5 rounded-md border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-2 py-1 text-[11px] text-[var(--sem-amber-text)]"
                      >
                        {(() => {
                          const tmpPwd = sessionTempPasswords[overview.companyOwner.email.toLowerCase()];
                          return tmpPwd
                            ? locale === "vi"
                              ? `Mật khẩu tạm: ${tmpPwd} (tự ẩn sau khi đăng nhập)`
                              : `Temp password: ${tmpPwd} (clears after sign-in)`
                            : locale === "vi"
                              ? "Mật khẩu tạm: đang chờ đăng nhập lần đầu"
                              : "Temp password: awaiting first sign-in";
                        })()}
                      </div>
                    )}
                  </div>
                ) : (
                  <p className="mt-2 mb-0 text-xs text-[var(--text-secondary)]">
                    {m.governance.ownerNotAssigned}
                  </p>
                )}
              </div>
              {isGlobalAdmin && (
                <div className="flex flex-col gap-1.5">
                  {overview.companyOwner?.identityId && (
                    <button
                      type="button"
                      data-testid="owner-set-temp-password-btn"
                      onClick={() =>
                        openTempPasswordModal({
                          identityId: overview.companyOwner!.identityId!,
                          fullName: overview.companyOwner!.fullName,
                          email: overview.companyOwner!.email,
                          employeeCode: overview.companyOwner!.employeeCode
                        })
                      }
                      className="wm-btn-secondary h-8 w-full text-xs"
                    >
                      {locale === "vi" ? "Đặt mật khẩu tạm" : "Set temporary password"}
                    </button>
                  )}
                  <button
                    type="button"
                    data-testid="provision-owner-btn"
                    onClick={() => setOwnerModalOpen(true)}
                    className="wm-btn-secondary h-8 w-full text-xs"
                  >
                    {m.governance.provisionOwnerButton}
                  </button>
                </div>
              )}
            </div>
          </div>

          {/* Software Entitlements & Per-App Admin Delegation */}
          <div className="wm-card overflow-hidden">
            <div className="border-b border-[var(--border-subtle)] px-5 py-4">
              <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                {m.governance.entitlementsTitle}
              </h2>
              <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)]">
                {m.governance.entitlementsSubtitle}
              </p>
            </div>

            <div className="divide-y divide-[var(--border-subtle)]">
              {catalog.map((product) => {
                const ent = entitlementByProduct.get(product.productCode);
                const enabled = Boolean(ent?.enabled);
                return (
                  <div
                    key={product.productCode}
                    data-testid={`entitlement-row-${product.productCode}`}
                    className="flex flex-col gap-3 px-5 py-4 md:flex-row md:items-center md:justify-between"
                  >
                    <div className="min-w-0 space-y-1.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-sm font-semibold text-[var(--text-primary)]">
                          {product.displayName}
                        </span>
                        <span className="text-xs font-mono text-[var(--text-muted)]">
                          {product.productCode}
                        </span>
                        <span className={enabled ? "wm-badge wm-badge-green" : "wm-badge wm-badge-neutral"}>
                          {enabled ? m.governance.enabledBadge : m.governance.disabledBadge}
                        </span>
                      </div>
                      {enabled && ent && (
                        <div className="flex flex-wrap gap-1.5 text-xs text-[var(--text-secondary)]">
                          <span>
                            Modules:{" "}
                            <strong className="font-mono text-[var(--text-primary)]">
                              {(ent.enabledModules ?? []).join(", ") || "—"}
                            </strong>
                          </span>
                          <span>·</span>
                          <span>
                            Features:{" "}
                            <strong className="tabular-nums text-[var(--text-primary)]">
                              {(ent.enabledFeatures ?? []).length}
                            </strong>
                          </span>
                        </div>
                      )}
                      {enabled && ent && (
                        <div className="flex flex-wrap items-center gap-1.5 text-xs">
                          <span className="text-[var(--text-muted)]">App Admin:</span>
                          {(ent.appAdmins ?? []).length === 0 ? (
                            <span className="text-[var(--sem-amber-text)]">
                              {m.governance.noAppAdminYet}
                            </span>
                          ) : (
                            (ent.appAdmins ?? []).map((adm) => (
                              <span
                                key={`${product.productCode}-${adm.subject}`}
                                className="inline-flex items-center gap-1 rounded-md border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-2 py-0.5 text-xs text-[var(--text-primary)]"
                              >
                                <span>{adm.fullName}</span>
                                {adm.implicitSingleAppOwner && (
                                  <span className="text-[11px] text-[var(--accent-primary)]">
                                    ({m.governance.implicitOwnerBadge})
                                  </span>
                                )}
                                {adm.autoInherited && (
                                  <span className="text-[11px] text-[var(--sem-amber-text)]">
                                    ({m.governance.autoInheritedBadge})
                                  </span>
                                )}
                              </span>
                            ))
                          )}
                        </div>
                      )}
                    </div>

                    <div className="grid grid-cols-1 gap-2 sm:flex sm:flex-wrap sm:items-center shrink-0">
                      {isGlobalAdmin && (
                        <button
                          type="button"
                          data-testid={`configure-entitlement-${product.productCode}`}
                          onClick={() => openConfigureProduct(product)}
                          className="wm-btn-secondary w-full sm:w-auto sm:h-8 px-3 text-xs"
                        >
                          {m.governance.configurePackageButton}
                        </button>
                      )}
                      {canManageCompany && enabled && overview.canDelegateAppAdmins && (
                        <button
                          type="button"
                          data-testid={`delegate-admins-${product.productCode}`}
                          onClick={() => openDelegateAdmins(product.productCode)}
                          className="wm-btn-primary w-full sm:w-auto sm:h-8 px-3 text-xs"
                        >
                          {m.governance.delegateAdminsButton}
                        </button>
                      )}
                      {canManageCompany && enabled && !overview.canDelegateAppAdmins && (
                        <span className="text-xs text-[var(--text-muted)]">
                          {m.governance.singleAppLockedHint}
                        </span>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>

          {/* Core HRM Employee Directory & Per-User Grants */}
          <div className="wm-card overflow-hidden">
            <div className="flex flex-col gap-3 border-b border-[var(--border-subtle)] px-4 py-4 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between sm:px-5">
              <div>
                <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                  {m.governance.coreHrmTitle}
                </h2>
                <p className="mt-1 mb-0 text-xs text-[var(--text-secondary)]">
                  {m.governance.coreHrmSubtitle}
                </p>
              </div>
              {canManageCompany && (
                <button
                  type="button"
                  data-testid="core-hrm-add-employee-btn"
                  onClick={() => setAddEmpOpen(true)}
                  className="wm-btn-primary w-full sm:w-auto sm:h-9 px-3.5 text-xs"
                >
                  {m.governance.addEmployeeButton}
                </button>
              )}
            </div>

            {/* Mobile Card List (< md) */}
            <div className="divide-y divide-[var(--border-subtle)] md:hidden">
              {overviewEmployees.length === 0 ? (
                <div className="px-4 py-8 text-center text-xs text-[var(--text-muted)]">
                  {m.common.noData}
                </div>
              ) : (
                overviewEmployees.map((emp) => {
                  const empGrants = emp.grants ?? [];
                  const empAdminProducts = emp.adminOfProducts ?? [];
                  return (
                    <div
                      key={`mobile-emp-${emp.identityId}`}
                      data-testid={`mobile-core-hrm-card-${emp.employeeCode}`}
                      className="p-4 space-y-2.5"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0">
                          <div className="truncate text-sm font-semibold text-[var(--text-primary)]">
                            {emp.fullName}
                          </div>
                          <div className="truncate text-xs text-[var(--text-secondary)]">
                            {emp.email}
                          </div>
                          {emp.tempPasswordPending && (
                            <div
                              data-testid={`mobile-temp-password-${emp.employeeCode}`}
                              className="mt-1 inline-block rounded border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-2 py-0.5 text-[11px] text-[var(--sem-amber-text)]"
                            >
                              {sessionTempPasswords[emp.email.toLowerCase()]
                                ? locale === "vi"
                                  ? `Mật khẩu tạm: ${sessionTempPasswords[emp.email.toLowerCase()]}`
                                  : `Temp password: ${sessionTempPasswords[emp.email.toLowerCase()]}`
                                : locale === "vi"
                                  ? "Mật khẩu tạm (chờ đăng nhập)"
                                  : "Temp password (pending sign-in)"}
                            </div>
                          )}
                        </div>
                        <span className="shrink-0 font-mono text-xs text-[var(--text-muted)]">
                          {emp.employeeCode}
                        </span>
                      </div>

                      {(emp.globalAdmin || emp.companyOwner || empAdminProducts.length > 0) && (
                        <div className="flex flex-wrap gap-1.5">
                          {emp.globalAdmin && (
                            <span className="wm-pill wm-pill-blue text-[11px]">
                              {locale === "vi" ? "Quản trị toàn hệ thống" : "System Superadmin"}
                            </span>
                          )}
                          {emp.companyOwner && (
                            <span className="wm-pill wm-pill-blue text-[11px]">
                              {locale === "vi" ? "Chủ doanh nghiệp" : "Company Owner"}
                            </span>
                          )}
                          {empAdminProducts.map((code) => (
                            <span key={code} className="wm-pill wm-pill-green text-[11px]">
                              Admin: {code}
                            </span>
                          ))}
                        </div>
                      )}

                      <div className="rounded-lg bg-[var(--surface-inset)] px-3 py-2 text-xs">
                        {empGrants.length === 0 ? (
                          <span className="text-[var(--text-muted)]">
                            {locale === "vi" ? "Chưa cấp quyền phần mềm" : "No app grants yet"}
                          </span>
                        ) : (
                          <div className="space-y-1">
                            {empGrants.map((g) => (
                              <div key={g.productCode} className="flex flex-wrap items-center justify-between gap-1">
                                <span className="font-mono font-medium text-[var(--text-primary)]">
                                  {g.productCode}
                                </span>
                                <span className="text-[var(--text-secondary)]">
                                  {g.appRole} · {(g.effectiveModules ?? []).length} mod / {(g.effectiveFeatures ?? []).length} feat
                                </span>
                              </div>
                            ))}
                          </div>
                        )}
                      </div>

                      {canManageCompany && (
                        <div className="flex flex-wrap gap-2">
                          {!emp.globalAdmin && (
                            <button
                              type="button"
                              data-testid={`mobile-set-temp-pwd-${emp.employeeCode}`}
                              onClick={() =>
                                openTempPasswordModal({
                                  identityId: emp.identityId,
                                  fullName: emp.fullName,
                                  email: emp.email,
                                  employeeCode: emp.employeeCode
                                })
                              }
                              className="wm-btn-secondary flex-1 text-xs"
                            >
                              {locale === "vi" ? "Đặt mật khẩu tạm" : "Temp password"}
                            </button>
                          )}
                          <button
                            type="button"
                            onClick={() => openGrantModal(emp)}
                            className="wm-btn-secondary flex-1 text-xs"
                          >
                            {m.governance.manageGrantsButton}
                          </button>
                        </div>
                      )}
                    </div>
                  );
                })
              )}
            </div>

            {/* Desktop Table (md+) */}
            <div className="hidden md:block overflow-x-auto">
              <table className="wm-table w-full text-left text-sm">
                <thead>
                  <tr>
                    <th>{m.users.employeeCode}</th>
                    <th>{m.users.fullName}</th>
                    <th>{m.users.email}</th>
                    <th>Quyền phần mềm</th>
                    <th className="text-right">{m.common.actions}</th>
                  </tr>
                </thead>
                <tbody>
                  {overviewEmployees.length === 0 ? (
                    <tr>
                      <td colSpan={5} className="py-8 text-center text-xs text-[var(--text-muted)]">
                        {m.common.noData}
                      </td>
                    </tr>
                  ) : (
                    overviewEmployees.map((emp) => {
                      const empGrants = emp.grants ?? [];
                      const empAdminProducts = emp.adminOfProducts ?? [];
                      return (
                      <tr key={emp.identityId} data-testid={`core-hrm-row-${emp.employeeCode}`}>
                        <td className="font-mono text-xs">{emp.employeeCode}</td>
                        <td>
                          <div className="font-medium text-[var(--text-primary)]">{emp.fullName}</div>
                          <div className="mt-0.5 flex flex-wrap gap-1">
                            {emp.globalAdmin && (
                              <span className="wm-pill wm-pill-blue text-[11px]">
                                {locale === "vi" ? "Quản trị toàn hệ thống" : "System Superadmin"}
                              </span>
                            )}
                            {emp.companyOwner && (
                              <span className="wm-pill wm-pill-blue text-[11px]">
                                {locale === "vi" ? "Chủ doanh nghiệp" : "Company Owner"}
                              </span>
                            )}
                            {empAdminProducts.map((code) => (
                              <span key={code} className="wm-pill wm-pill-green text-[11px]">
                                Admin: {code}
                              </span>
                            ))}
                            {emp.tempPasswordPending && (
                              <span
                                data-testid={`temp-password-line-${emp.employeeCode}`}
                                className="wm-pill wm-pill-amber text-[11px]"
                              >
                                {sessionTempPasswords[emp.email.toLowerCase()]
                                  ? locale === "vi"
                                    ? `Mật khẩu tạm: ${sessionTempPasswords[emp.email.toLowerCase()]}`
                                    : `Temp password: ${sessionTempPasswords[emp.email.toLowerCase()]}`
                                  : locale === "vi"
                                    ? "Mật khẩu tạm (chờ đăng nhập)"
                                    : "Temp password (pending sign-in)"}
                              </span>
                            )}
                          </div>
                        </td>
                        <td className="text-xs text-[var(--text-secondary)]">{emp.email}</td>
                        <td className="text-xs">
                          {empGrants.length === 0 ? (
                            <span className="text-[var(--text-muted)]">—</span>
                          ) : (
                            <div className="space-y-1">
                              {empGrants.map((g) => (
                                <div key={g.productCode}>
                                  <span className="font-mono font-medium text-[var(--text-primary)]">
                                    {g.productCode}
                                  </span>{" "}
                                  <span className="text-[var(--text-secondary)]">
                                    ({g.appRole} · {(g.effectiveModules ?? []).length} mod /{" "}
                                    {(g.effectiveFeatures ?? []).length} feat)
                                  </span>
                                </div>
                              ))}
                            </div>
                          )}
                        </td>
                        <td className="text-right">
                          {canManageCompany && (
                            <div className="inline-flex items-center justify-end gap-1.5">
                              {!emp.globalAdmin && (
                                <button
                                  type="button"
                                  data-testid={`set-temp-pwd-${emp.employeeCode}`}
                                  onClick={() =>
                                    openTempPasswordModal({
                                      identityId: emp.identityId,
                                      fullName: emp.fullName,
                                      email: emp.email,
                                      employeeCode: emp.employeeCode
                                    })
                                  }
                                  className="wm-btn-secondary h-8 px-2.5 text-xs"
                                >
                                  {locale === "vi" ? "Đặt mật khẩu tạm" : "Temp password"}
                                </button>
                              )}
                              <button
                                type="button"
                                data-testid={`manage-grants-${emp.employeeCode}`}
                                onClick={() => openGrantModal(emp)}
                                className="wm-btn-secondary h-8 px-3 text-xs"
                              >
                                {m.governance.manageGrantsButton}
                              </button>
                            </div>
                          )}
                        </td>
                      </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </>
      )}

      {/* Modal 1: Global Admin Provisions Company Owner */}
      <ModalDialog
        open={ownerModalOpen}
        title={m.governance.provisionOwnerTitle}
        closeLabel={m.common.close}
        testId="provision-owner-modal"
        onClose={() => setOwnerModalOpen(false)}
      >
        <form onSubmit={(e) => void handleProvisionOwner(e)} className="space-y-4">
          <div>
            <label htmlFor="owner-code" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.employeeCode}
            </label>
            <input
              id="owner-code"
              type="text"
              required
              value={ownerCode}
              onChange={(e) => setOwnerCode(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div>
            <label htmlFor="owner-email" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.email}
            </label>
            <input
              id="owner-email"
              type="email"
              required
              autoComplete="email"
              value={ownerEmail}
              onChange={(e) => setOwnerEmail(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm"
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="owner-first" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.firstName}
              </label>
              <input
                id="owner-first"
                type="text"
                required
                value={ownerFirstName}
                onChange={(e) => setOwnerFirstName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
            <div>
              <label htmlFor="owner-last" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.lastName}
              </label>
              <input
                id="owner-last"
                type="text"
                required
                value={ownerLastName}
                onChange={(e) => setOwnerLastName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
          </div>
          <div>
            <div className="mb-1 flex items-center justify-between gap-2">
              <label htmlFor="owner-temp-password" className="block text-xs font-medium text-[var(--text-primary)]">
                {locale === "vi" ? "Mật khẩu tạm (tùy chọn)" : "Temporary password (optional)"}
              </label>
              <button
                type="button"
                data-testid="generate-owner-temp-password-btn"
                onClick={() => setOwnerTempPassword(generateTempPassword())}
                className="border-0 bg-transparent p-0 text-xs font-medium text-[var(--accent-primary)] hover:underline cursor-pointer"
              >
                {locale === "vi" ? "Tạo tự động" : "Auto-generate"}
              </button>
            </div>
            <input
              id="owner-temp-password"
              data-testid="owner-temp-password-input"
              type="text"
              autoComplete="new-password"
              value={ownerTempPassword}
              onChange={(e) => setOwnerTempPassword(e.target.value)}
              placeholder={
                locale === "vi"
                  ? "Để trống để gửi email kích hoạt (tối thiểu 12 ký tự nếu nhập)"
                  : "Leave blank to email activation link (min 12 chars if set)"
              }
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
            <p className="mt-1 mb-0 text-[11px] text-[var(--text-muted)]">
              {locale === "vi"
                ? "Gồm chữ hoa, chữ thường, số và ký tự đặc biệt. Dòng mật khẩu tạm sẽ tự ẩn sau khi tài khoản đăng nhập."
                : "Include upper, lower, digit, and symbol. Automatically clears after the user signs in."}
            </p>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setOwnerModalOpen(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {m.common.cancel}
            </button>
            <button type="submit" disabled={busy} className="wm-btn-primary h-9 px-4 text-xs">
              {m.common.save}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Modal 2: Global Admin Configures Product/Module/Feature Ceiling */}
      <ModalDialog
        open={configProduct !== null}
        title={configProduct ? m.governance.configurePackageTitle(configProduct.displayName) : ""}
        size="lg"
        closeLabel={m.common.close}
        testId="configure-entitlement-modal"
        onClose={() => setConfigProduct(null)}
      >
        {configProduct && (
          <form onSubmit={(e) => void handleSaveEntitlement(e)} className="space-y-4">
            <label className="flex items-center gap-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3.5 py-2.5 text-sm font-medium text-[var(--text-primary)] cursor-pointer">
              <input
                type="checkbox"
                data-testid="entitlement-enabled-checkbox"
                checked={cfgEnabled}
                onChange={(e) => setCfgEnabled(e.target.checked)}
                className="h-4 w-4"
              />
              <span>{m.governance.productEnabledLabel}</span>
            </label>

            {cfgEnabled && (
              <div className="space-y-3">
                {configProduct.modules.map((mod) => {
                  const modFeatCodes = mod.features.map((f) => f.code);
                  const modChecked = cfgModules.includes(mod.code);
                  return (
                    <fieldset
                      key={mod.code}
                      className="rounded-lg border border-[var(--border-subtle)] p-3.5 space-y-2"
                    >
                      <label className="flex items-center gap-2 text-sm font-semibold text-[var(--text-primary)] cursor-pointer">
                        <input
                          type="checkbox"
                          checked={modChecked}
                          onChange={() => toggleConfigModule(mod.code, modFeatCodes)}
                          className="h-4 w-4"
                        />
                        <span>{mod.name}</span>
                        <span className="font-mono text-xs font-normal text-[var(--text-muted)]">
                          {mod.code}
                        </span>
                      </label>
                      <div className="grid gap-1.5 pl-6 sm:grid-cols-2">
                        {mod.features.map((feat) => (
                          <label
                            key={feat.code}
                            className="flex items-center gap-2 text-xs text-[var(--text-secondary)] cursor-pointer"
                          >
                            <input
                              type="checkbox"
                              checked={cfgFeatures.includes(feat.code)}
                              onChange={() => toggleConfigFeature(mod.code, feat.code)}
                              className="h-3.5 w-3.5"
                            />
                            <span>{feat.name}</span>
                          </label>
                        ))}
                      </div>
                    </fieldset>
                  );
                })}
              </div>
            )}

            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setConfigProduct(null)}
                className="wm-btn-secondary h-9 px-4 text-xs"
              >
                {m.common.cancel}
              </button>
              <button
                type="submit"
                data-testid="save-entitlement-btn"
                disabled={busy}
                className="wm-btn-primary h-9 px-4 text-xs"
              >
                {m.common.save}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      {/* Modal 3: Company Owner Delegates App Admins (Multi-App Mode) */}
      <ModalDialog
        open={delegateProductCode !== null}
        title={delegateProductCode ? m.governance.delegateAdminsTitle(delegateProductCode) : ""}
        closeLabel={m.common.close}
        testId="delegate-admins-modal"
        onClose={() => setDelegateProductCode(null)}
      >
        <form onSubmit={(e) => void handleSaveAppAdmins(e)} className="space-y-4">
          <div className="space-y-2">
            {(overview?.employees ?? [])
              .filter((emp) => emp.status === "ACTIVE")
              .map((emp) => {
                const checked = selectedAdminIds.includes(emp.identityId);
                return (
                  <label
                    key={emp.identityId}
                    className="flex items-center justify-between gap-3 rounded-lg border border-[var(--border-subtle)] px-3.5 py-2.5 text-sm cursor-pointer"
                  >
                    <div className="flex items-center gap-2.5 min-w-0">
                      <input
                        type="checkbox"
                        checked={checked}
                        onChange={(e) => {
                          if (e.target.checked) {
                            setSelectedAdminIds((prev) =>
                              prev.includes(emp.identityId) ? prev : [...prev, emp.identityId]
                            );
                          } else {
                            setSelectedAdminIds((prev) => prev.filter((id) => id !== emp.identityId));
                          }
                        }}
                        className="h-4 w-4"
                      />
                      <div className="min-w-0">
                        <div className="truncate font-medium text-[var(--text-primary)]">
                          {emp.fullName}
                        </div>
                        <div className="truncate text-xs text-[var(--text-secondary)]">
                          {emp.email} · <span className="font-mono">{emp.employeeCode}</span>
                        </div>
                      </div>
                    </div>
                  </label>
                );
              })}
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setDelegateProductCode(null)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              data-testid="save-app-admins-btn"
              disabled={busy}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {m.common.save}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Modal 4: Core HRM Add Employee */}
      <ModalDialog
        open={addEmpOpen}
        title={m.governance.addEmployeeTitle}
        closeLabel={m.common.close}
        testId="core-hrm-add-employee-modal"
        onClose={() => setAddEmpOpen(false)}
      >
        <form onSubmit={(e) => void handleAddEmployee(e)} className="space-y-4">
          <div>
            <label htmlFor="emp-code" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.employeeCode}
            </label>
            <input
              id="emp-code"
              type="text"
              required
              placeholder="NV-002"
              value={empCode}
              onChange={(e) => setEmpCode(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div>
            <label htmlFor="emp-email" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {m.users.email}
            </label>
            <input
              id="emp-email"
              type="email"
              required
              autoComplete="email"
              value={empEmail}
              onChange={(e) => setEmpEmail(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm"
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="emp-first" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.firstName}
              </label>
              <input
                id="emp-first"
                type="text"
                required
                value={empFirstName}
                onChange={(e) => setEmpFirstName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
            <div>
              <label htmlFor="emp-last" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {m.users.lastName}
              </label>
              <input
                id="emp-last"
                type="text"
                required
                value={empLastName}
                onChange={(e) => setEmpLastName(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
          </div>
          <div>
            <div className="mb-1 flex items-center justify-between gap-2">
              <label htmlFor="emp-temp-password" className="block text-xs font-medium text-[var(--text-primary)]">
                {locale === "vi" ? "Mật khẩu tạm (tùy chọn)" : "Temporary password (optional)"}
              </label>
              <button
                type="button"
                data-testid="generate-emp-temp-password-btn"
                onClick={() => setEmpTempPassword(generateTempPassword())}
                className="border-0 bg-transparent p-0 text-xs font-medium text-[var(--accent-primary)] hover:underline cursor-pointer"
              >
                {locale === "vi" ? "Tạo tự động" : "Auto-generate"}
              </button>
            </div>
            <input
              id="emp-temp-password"
              data-testid="emp-temp-password-input"
              type="text"
              autoComplete="new-password"
              value={empTempPassword}
              onChange={(e) => setEmpTempPassword(e.target.value)}
              placeholder={
                locale === "vi"
                  ? "Để trống để gửi email kích hoạt (tối thiểu 12 ký tự nếu nhập)"
                  : "Leave blank to email activation link (min 12 chars if set)"
              }
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
            <p className="mt-1 mb-0 text-[11px] text-[var(--text-muted)]">
              {locale === "vi"
                ? "Gồm chữ hoa, chữ thường, số và ký tự đặc biệt. Dòng mật khẩu tạm sẽ tự ẩn sau khi tài khoản đăng nhập."
                : "Include upper, lower, digit, and symbol. Automatically clears after the user signs in."}
            </p>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setAddEmpOpen(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              data-testid="submit-core-hrm-employee-btn"
              disabled={busy}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {m.common.save}
            </button>
          </div>
        </form>
      </ModalDialog>

      {/* Modal 4b: Set / Reset Temporary Password for Existing Owner or Employee */}
      <ModalDialog
        open={tempPwdTarget !== null}
        title={
          tempPwdTarget
            ? locale === "vi"
              ? `Đặt mật khẩu tạm · ${tempPwdTarget.fullName}`
              : `Set Temporary Password · ${tempPwdTarget.fullName}`
            : ""
        }
        closeLabel={m.common.close}
        testId="set-temp-password-modal"
        onClose={() => {
          setTempPwdTarget(null);
          setTempPwdModalError(null);
        }}
      >
        {tempPwdTarget && (
          <form onSubmit={(e) => void handleSetTempPassword(e)} className="space-y-4">
            <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3 py-2 text-xs text-[var(--text-secondary)]">
              <div className="font-medium text-[var(--text-primary)]">{tempPwdTarget.fullName}</div>
              <div>
                {tempPwdTarget.email}
                {tempPwdTarget.employeeCode ? ` · ${tempPwdTarget.employeeCode}` : ""}
              </div>
            </div>
            {tempPwdModalError && (
              <div role="alert" className="wm-alert-error px-3 py-2 text-xs">
                {tempPwdModalError}
              </div>
            )}
            <div>
              <div className="mb-1 flex items-center justify-between gap-2">
                <label htmlFor="reset-temp-pwd" className="text-xs font-medium text-[var(--text-primary)]">
                  {locale === "vi" ? "Mật khẩu tạm mới" : "New temporary password"}
                </label>
                <button
                  type="button"
                  data-testid="generate-reset-temp-password-btn"
                  onClick={() => {
                    setResetTempPassword(generateTempPassword());
                    setTempPwdModalError(null);
                  }}
                  className="border-0 bg-transparent p-0 text-xs font-medium text-[var(--accent-primary)] hover:underline cursor-pointer"
                >
                  {locale === "vi" ? "Tạo tự động" : "Auto-generate"}
                </button>
              </div>
              <input
                id="reset-temp-pwd"
                data-testid="reset-temp-password-input"
                type="text"
                required
                autoComplete="new-password"
                value={resetTempPassword}
                onChange={(e) => {
                  setResetTempPassword(e.target.value);
                  setTempPwdModalError(null);
                }}
                className="wm-input font-mono text-xs"
              />
              <p className="mt-1 mb-0 text-[11px] text-[var(--text-muted)]">
                {locale === "vi"
                  ? "Tối thiểu 12 ký tự gồm chữ hoa, chữ thường, số và ký tự đặc biệt. Mật khẩu này có hiệu lực ngay lập tức trên Keycloak; người dùng sẽ đổi mật khẩu khi đăng nhập lần đầu và dòng mật khẩu tạm sẽ tự ẩn."
                  : "At least 12 characters with uppercase, lowercase, digit, and symbol. Applied immediately in Keycloak; user changes it on first sign-in and the temporary password badge clears automatically."}
              </p>
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => {
                  setTempPwdTarget(null);
                  setTempPwdModalError(null);
                }}
                className="wm-btn-secondary h-9 px-4 text-xs"
              >
                {m.common.cancel}
              </button>
              <button
                type="submit"
                data-testid="submit-reset-temp-password-btn"
                disabled={busy}
                className="wm-btn-primary h-9 px-4 text-xs"
              >
                {locale === "vi" ? "Áp dụng mật khẩu tạm" : "Apply temporary password"}
              </button>
            </div>
          </form>
        )}
      </ModalDialog>

      {/* Modal 5: Core HRM Employee App/Module/Feature Grants (Ceiling-Enforced) */}
      <ModalDialog
        open={grantEmployee !== null}
        title={grantEmployee ? m.governance.manageGrantsTitle(grantEmployee.fullName) : ""}
        size="lg"
        closeLabel={m.common.close}
        testId="manage-grants-modal"
        onClose={() => setGrantEmployee(null)}
      >
        {grantEmployee && (
          <form onSubmit={(e) => void handleSaveUserGrant(e)} className="space-y-4">
            {entitledProducts.length === 0 ? (
              <p className="m-0 text-sm text-[var(--text-secondary)]">
                {m.governance.noEntitledAppsForGrant}
              </p>
            ) : (
              <>
                <p className="m-0 text-xs text-[var(--text-secondary)]">{m.governance.ceilingHint}</p>
                <div className="grid gap-3 sm:grid-cols-2">
                  <div>
                    <label htmlFor="grant-product" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                      Phần mềm
                    </label>
                    <select
                      id="grant-product"
                      value={grantProductCode}
                      onChange={(e) => loadGrantStateForProduct(grantEmployee, e.target.value)}
                      className="wm-select h-10 w-full text-sm"
                    >
                      {entitledProducts.map((ent) => (
                        <option key={ent.productCode} value={ent.productCode}>
                          {ent.displayName} ({ent.productCode})
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label htmlFor="grant-role" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                      {m.governance.appRoleLabel}
                    </label>
                    <select
                      id="grant-role"
                      value={grantAppRole}
                      onChange={(e) => setGrantAppRole(e.target.value)}
                      className="wm-select h-10 w-full text-sm"
                    >
                      {APP_ROLE_OPTIONS.map((role) => (
                        <option key={role} value={role}>
                          {role}
                        </option>
                      ))}
                    </select>
                  </div>
                </div>

                <label className="flex items-center gap-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3.5 py-2.5 text-sm font-medium text-[var(--text-primary)] cursor-pointer">
                  <input
                    type="checkbox"
                    checked={grantActive}
                    onChange={(e) => setGrantActive(e.target.checked)}
                    className="h-4 w-4"
                  />
                  <span>{m.governance.grantActiveLabel}</span>
                </label>

                {grantActive && activeGrantProductCatalog && activeGrantCeiling && (
                  <div className="space-y-2.5">
                    {activeGrantProductCatalog.modules
                      .filter((mod) => activeGrantCeiling.enabledModules.includes(mod.code))
                      .map((mod) => {
                        const allowedFeats = mod.features.filter((f) =>
                          activeGrantCeiling.enabledFeatures.includes(f.code)
                        );
                        const allowedFeatCodes = allowedFeats.map((f) => f.code);
                        const modChecked = grantModules.includes(mod.code);
                        return (
                          <fieldset
                            key={mod.code}
                            className="rounded-lg border border-[var(--border-subtle)] p-3 space-y-2"
                          >
                            <label className="flex items-center gap-2 text-sm font-semibold text-[var(--text-primary)] cursor-pointer">
                              <input
                                type="checkbox"
                                checked={modChecked}
                                onChange={() => {
                                  if (modChecked) {
                                    setGrantModules((prev) => prev.filter((c) => c !== mod.code));
                                    setGrantFeatures((fPrev) =>
                                      fPrev.filter((f) => !allowedFeatCodes.includes(f))
                                    );
                                  } else {
                                    setGrantModules((prev) =>
                                      prev.includes(mod.code) ? prev : [...prev, mod.code]
                                    );
                                    setGrantFeatures((fPrev) =>
                                      Array.from(new Set([...fPrev, ...allowedFeatCodes]))
                                    );
                                  }
                                }}
                                className="h-4 w-4"
                              />
                              <span>{mod.name}</span>
                            </label>
                            <div className="grid gap-1.5 pl-6 sm:grid-cols-2">
                              {allowedFeats.map((feat) => (
                                <label
                                  key={feat.code}
                                  className="flex items-center gap-2 text-xs text-[var(--text-secondary)] cursor-pointer"
                                >
                                  <input
                                    type="checkbox"
                                    checked={grantFeatures.includes(feat.code)}
                                    onChange={() => {
                                      const has = grantFeatures.includes(feat.code);
                                      if (has) {
                                        setGrantFeatures((prev) => prev.filter((f) => f !== feat.code));
                                      } else {
                                        setGrantFeatures((prev) =>
                                          prev.includes(feat.code) ? prev : [...prev, feat.code]
                                        );
                                        setGrantModules((mPrev) =>
                                          mPrev.includes(mod.code) ? mPrev : [...mPrev, mod.code]
                                        );
                                      }
                                    }}
                                    className="h-3.5 w-3.5"
                                  />
                                  <span>{feat.name}</span>
                                </label>
                              ))}
                            </div>
                          </fieldset>
                        );
                      })}
                  </div>
                )}
              </>
            )}

            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setGrantEmployee(null)}
                className="wm-btn-secondary h-9 px-4 text-xs"
              >
                {m.common.cancel}
              </button>
              {entitledProducts.length > 0 && (
                <button
                  type="submit"
                  data-testid="save-user-grant-btn"
                  disabled={busy}
                  className="wm-btn-primary h-9 px-4 text-xs"
                >
                  {m.common.save}
                </button>
              )}
            </div>
          </form>
        )}
      </ModalDialog>
      {/* Modal 6: Global Admin Configures Commercial Limits & White-Label Branding */}
      <ModalDialog
        open={commModalOpen}
        title={locale === "vi" ? "Cấu hình gói thương mại & Thương hiệu doanh nghiệp" : "Enterprise Commercial & Branding"}
        closeLabel={m.common.close}
        testId="commercial-config-modal"
        onClose={() => setCommModalOpen(false)}
      >
        <form onSubmit={(e) => void handleSaveCommercial(e)} className="space-y-4">
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="comm-seats" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {locale === "vi" ? "Giới hạn nhân sự (để trống = không giới hạn)" : "Seat limit (blank = unlimited)"}
              </label>
              <input
                id="comm-seats"
                type="number"
                min={1}
                value={commSeatLimit}
                onChange={(e) => setCommSeatLimit(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm font-mono"
              />
            </div>
            <div>
              <label htmlFor="comm-grace" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {locale === "vi" ? "Số ngày ân hạn (Grace Period)" : "Grace period (days)"}
              </label>
              <input
                id="comm-grace"
                type="number"
                min={1}
                max={90}
                value={commGraceDays}
                onChange={(e) => setCommGraceDays(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm font-mono"
              />
            </div>
          </div>
          <div>
            <label htmlFor="comm-expires" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {locale === "vi" ? "Ngày hết hạn gói (tùy chọn)" : "Subscription expiry date (optional)"}
            </label>
            <input
              id="comm-expires"
              type="date"
              value={commExpiresAt}
              onChange={(e) => setCommExpiresAt(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div>
            <label htmlFor="comm-domains" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
              {locale === "vi" ? "Tên miền email doanh nghiệp (phân cách dấu phẩy)" : "Allowed corporate email domains (comma-separated)"}
            </label>
            <input
              id="comm-domains"
              type="text"
              placeholder="congtya.vn, subsidiary.vn"
              value={commDomains}
              onChange={(e) => setCommDomains(e.target.value)}
              className="wm-input h-10 w-full px-3 text-sm font-mono"
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label htmlFor="comm-logo" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {locale === "vi" ? "URL Logo doanh nghiệp" : "Enterprise Logo URL"}
              </label>
              <input
                id="comm-logo"
                type="url"
                placeholder="https://company.vn/logo.png"
                value={commLogoUrl}
                onChange={(e) => setCommLogoUrl(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm"
              />
            </div>
            <div>
              <label htmlFor="comm-color" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                {locale === "vi" ? "Màu thương hiệu (HEX)" : "Brand accent (HEX)"}
              </label>
              <input
                id="comm-color"
                type="text"
                placeholder="#0f766e"
                value={commPrimaryColor}
                onChange={(e) => setCommPrimaryColor(e.target.value)}
                className="wm-input h-10 w-full px-3 text-sm font-mono"
              />
            </div>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={() => setCommModalOpen(false)}
              className="wm-btn-secondary h-9 px-4 text-xs"
            >
              {m.common.cancel}
            </button>
            <button
              type="submit"
              data-testid="save-commercial-btn"
              disabled={busy}
              className="wm-btn-primary h-9 px-4 text-xs"
            >
              {m.common.save}
            </button>
          </div>
        </form>
      </ModalDialog>
      {/* Modal 7: QTS-First Co-branding & Risk-based MFA Policy (Global Admin & Company Owner) */}
      <ModalDialog
        open={brandModalOpen}
        title={
          locale === "vi"
            ? "Nhận diện QTS Co-brand & Chính sách MFA"
            : "QTS Co-branding & MFA Policy"
        }
        subtitle={
          locale === "vi"
            ? "Thương hiệu QTS luôn hiện diện cố định song hành cùng logo doanh nghiệp của bạn."
            : "QTS Identity stays prominently anchored alongside your enterprise logo and accent."
        }
        closeLabel={m.common.close}
        testId="brand-mfa-modal"
        onClose={() => setBrandModalOpen(false)}
      >
        {(() => {
          const contrast = hexContrastOnWhite(brandPrimaryColor);
          const contrastOk = contrast !== null && contrast >= 4.5;
          const previewAccent = contrastOk ? brandPrimaryColor : "#1d4ed8";
          const safeLogo = isSafeLogoUrl(brandLogoUrl);
          return (
            <form onSubmit={(e) => void handleSaveBrandMfa(e)} className="space-y-4">
              {/* Live QTS-First Co-brand Login Preview */}
              <div className="rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-4 space-y-3">
                <div className="text-[11px] font-medium uppercase tracking-wide text-[var(--text-muted)]">
                  {locale === "vi" ? "Xem trước màn hình đăng nhập" : "Live Login Lockup Preview"}
                </div>
                <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-card)] p-4 space-y-3">
                  <div className="flex items-center gap-2.5">
                    <QtsBrandMark size={30} />
                    {safeLogo && (
                      <>
                        <span className="text-xs font-semibold text-[var(--text-muted)]">×</span>
                        <img
                          src={brandLogoUrl.trim()}
                          alt="Enterprise preview"
                          className="h-7 w-7 rounded object-contain bg-white p-0.5 border border-[var(--border-subtle)]"
                        />
                      </>
                    )}
                    <div className="min-w-0">
                      <div className="truncate text-xs font-semibold text-[var(--text-primary)]">
                        QTS SSO {overview?.tenantDisplayName ? `· ${overview.tenantDisplayName}` : ""}
                      </div>
                      <div className="text-[11px] text-[var(--text-muted)]">
                        Protected by QTS Identity
                      </div>
                    </div>
                  </div>
                  <div
                    className="rounded-lg py-2 text-center text-xs font-semibold text-white"
                    style={{ backgroundColor: previewAccent }}
                  >
                    {locale === "vi" ? "Tiếp tục đăng nhập" : "Continue to sign in"}
                  </div>
                </div>
              </div>

              <div>
                <label htmlFor="brand-logo-url" className="mb-1 block text-xs font-medium text-[var(--text-primary)]">
                  {locale === "vi" ? "URL Logo doanh nghiệp (https://...)" : "Enterprise Logo URL (https://...)"}
                </label>
                <input
                  id="brand-logo-url"
                  type="url"
                  placeholder="https://congty.vn/logo.png"
                  value={brandLogoUrl}
                  onChange={(e) => setBrandLogoUrl(e.target.value)}
                  className="wm-input h-10 w-full px-3 text-sm"
                />
              </div>

              <div>
                <div className="mb-1 flex items-center justify-between gap-2">
                  <label htmlFor="brand-color" className="block text-xs font-medium text-[var(--text-primary)]">
                    {locale === "vi" ? "Màu nhấn doanh nghiệp (HEX)" : "Enterprise Accent Color (HEX)"}
                  </label>
                  {contrast !== null && (
                    <span className={contrastOk ? "wm-pill wm-pill-green text-[11px]" : "wm-pill wm-pill-amber text-[11px]"}>
                      {contrast}:1 {contrastOk ? "WCAG AA" : locale === "vi" ? "Hơi sáng (tự dùng màu QTS)" : "Low contrast"}
                    </span>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  <input
                    type="color"
                    aria-label="Color picker"
                    value={/^#[0-9a-fA-F]{6}$/.test(brandPrimaryColor) ? brandPrimaryColor : "#1d4ed8"}
                    onChange={(e) => setBrandPrimaryColor(e.target.value)}
                    className="h-10 w-12 shrink-0 cursor-pointer rounded-lg border border-[var(--border-subtle)] bg-transparent p-1"
                  />
                  <input
                    id="brand-color"
                    type="text"
                    placeholder="#1d4ed8"
                    value={brandPrimaryColor}
                    onChange={(e) => setBrandPrimaryColor(e.target.value)}
                    className="wm-input h-10 w-full px-3 text-sm font-mono"
                  />
                </div>
              </div>

              <div className="flex justify-end gap-2 pt-1">
                <button
                  type="submit"
                  data-testid="save-brand-mfa-btn"
                  disabled={busy}
                  className="wm-btn-primary h-10 px-4 text-xs"
                >
                  {locale === "vi" ? "Lưu logo & màu sắc" : "Save branding"}
                </button>
              </div>

              <div className="border-t border-[var(--border-subtle)] pt-4 space-y-3">
                <div>
                  <label htmlFor="brand-mfa-policy" className="mb-1 block text-xs font-semibold text-[var(--text-primary)]">
                    {locale === "vi" ? "Chính sách Xác thực đa lớp (MFA / Passkey)" : "Multi-Factor Authentication Policy"}
                  </label>
                  <p className="mb-2 text-[11px] text-[var(--text-muted)]">
                    {locale === "vi"
                      ? "Thay đổi chính sách MFA tách riêng với logo và yêu cầu xác thực bước 2 (LoA 2). Tài khoản quản trị luôn duy trì MFA bắt buộc."
                      : "MFA policy changes are separated from branding and require Step-Up MFA (LoA 2). Administrators always keep mandatory MFA."}
                  </p>
                  <select
                    id="brand-mfa-policy"
                    data-testid="brand-mfa-policy-select"
                    value={brandMfaPolicy}
                    onChange={(e) => {
                      setBrandMfaPolicy(e.target.value as MfaPolicy);
                      setBrandMfaPolicyDirty(true);
                    }}
                    className="wm-select h-10 w-full px-3 text-sm"
                  >
                    <option value="RISK_BASED">
                      {locale === "vi"
                        ? "Phân tầng theo rủi ro — Bắt buộc Quản trị & Chủ DN (Khuyến nghị)"
                        : "Risk-Based — Mandatory for Admins & Owners (Recommended)"}
                    </option>
                    <option value="REQUIRED_ALL">
                      {locale === "vi"
                        ? "Bắt buộc 100% toàn bộ nhân sự doanh nghiệp (Chuẩn ISO/Tài chính)"
                        : "Mandatory 100% Organization-wide (ISO / Finance)"}
                    </option>
                    <option value="OPTIONAL">
                      {locale === "vi" ? "Tùy chọn theo người dùng (quản trị viên vẫn bắt buộc MFA)" : "Optional per user (admins still require MFA)"}
                    </option>
                  </select>
                </div>

                <div className="flex justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setBrandModalOpen(false)}
                    className="wm-btn-secondary h-10 px-4 text-xs"
                  >
                    {m.common.cancel}
                  </button>
                  <button
                    type="button"
                    data-testid="save-mfa-policy-btn"
                    disabled={busy || (!brandMfaPolicyKnown && !brandMfaPolicyDirty)}
                    onClick={() => void handleSaveMfaPolicy()}
                    className="wm-btn-primary h-10 px-4 text-xs"
                  >
                    {locale === "vi" ? "Lưu chính sách MFA (LoA 2)" : "Update MFA Policy (LoA 2)"}
                  </button>
                </div>
              </div>
            </form>
          );
        })()}
      </ModalDialog>
    </section>
  );
}
