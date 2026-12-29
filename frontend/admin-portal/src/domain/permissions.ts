import type {
  CatalogModule,
  EmployeeGovernanceView
} from "../api/types";

export interface PermissionDraftState {
  enabled: boolean;
  modules: string[];
  features: string[];
  appRole?: string;
}

export interface PermissionDiffSummary {
  hasChanges: boolean;
  enabledChanged: boolean;
  roleChanged: boolean;
  addedModules: string[];
  removedModules: string[];
  addedFeatures: string[];
  removedFeatures: string[];
  affectedUserCount: number;
  affectedUserNames: string[];
}

export interface ModuleProgress {
  selectedCount: number;
  totalCount: number;
  state: "none" | "partial" | "all";
}

function uniqueSorted(items: string[]): string[] {
  return Array.from(new Set(items)).sort();
}

export function computeModuleProgress(
  mod: CatalogModule,
  selectedFeatures: string[],
  selectedModules?: string[]
): ModuleProgress {
  const totalCount = mod.features.length;
  if (totalCount === 0) {
    const enabled = selectedModules ? selectedModules.includes(mod.code) : false;
    return { selectedCount: enabled ? 1 : 0, totalCount: 1, state: enabled ? "all" : "none" };
  }
  const selectedSet = new Set(selectedFeatures);
  const selectedCount = mod.features.filter((f) => selectedSet.has(f.code)).length;
  const state =
    selectedCount === 0 ? "none" : selectedCount === totalCount ? "all" : "partial";
  return { selectedCount, totalCount, state };
}

export function computePermissionDiff(
  baseline: PermissionDraftState,
  draft: PermissionDraftState,
  productCode: string,
  activeEmployees: EmployeeGovernanceView[] = []
): PermissionDiffSummary {
  const baseModSet = new Set(baseline.modules);
  const draftModSet = new Set(draft.modules);
  const baseFeatSet = new Set(baseline.features);
  const draftFeatSet = new Set(draft.features);

  const addedModules = uniqueSorted(draft.modules.filter((m) => !baseModSet.has(m)));
  const removedModules = uniqueSorted(baseline.modules.filter((m) => !draftModSet.has(m)));
  const addedFeatures = uniqueSorted(draft.features.filter((f) => !baseFeatSet.has(f)));
  const removedFeatures = uniqueSorted(baseline.features.filter((f) => !draftFeatSet.has(f)));

  const enabledChanged = baseline.enabled !== draft.enabled;
  const roleChanged = (baseline.appRole ?? "") !== (draft.appRole ?? "");
  const hasChanges =
    enabledChanged ||
    roleChanged ||
    addedModules.length > 0 ||
    removedModules.length > 0 ||
    addedFeatures.length > 0 ||
    removedFeatures.length > 0;

  // Determine active users currently holding any removed module/feature (or affected by disabling the product)
  const removedModSet = new Set(removedModules);
  const removedFeatSet = new Set(removedFeatures);
  const disablingProduct = baseline.enabled && !draft.enabled;

  const affectedUsers = activeEmployees.filter((emp) => {
    if (emp.status !== "ACTIVE") return false;
    const grant = emp.grants.find((g) => g.productCode === productCode && g.active);
    if (!grant) return false;
    if (disablingProduct) return true;
    return (
      grant.effectiveModules.some((m) => removedModSet.has(m)) ||
      grant.effectiveFeatures.some((f) => removedFeatSet.has(f))
    );
  });

  return {
    hasChanges,
    enabledChanged,
    roleChanged,
    addedModules,
    removedModules,
    addedFeatures,
    removedFeatures,
    affectedUserCount: affectedUsers.length,
    affectedUserNames: affectedUsers.map((u) => u.fullName || u.email)
  };
}

export function humanizeAppRole(role: string, locale: "vi" | "en"): string {
  const viMap: Record<string, string> = {
    DIRECTOR: "Giám đốc",
    MANAGER: "Quản lý",
    HR: "Nhân sự",
    ACCOUNTANT: "Kế toán",
    WAREHOUSE: "Thủ kho",
    BUYER: "Mua hàng",
    ASSET_MANAGER: "Quản lý tài sản",
    MARKETER: "Marketing",
    EMPLOYEE: "Nhân viên"
  };
  const enMap: Record<string, string> = {
    DIRECTOR: "Director",
    MANAGER: "Manager",
    HR: "HR",
    ACCOUNTANT: "Accountant",
    WAREHOUSE: "Warehouse",
    BUYER: "Buyer",
    ASSET_MANAGER: "Asset Manager",
    MARKETER: "Marketing",
    EMPLOYEE: "Employee"
  };
  const key = role.trim().toUpperCase();
  return (locale === "vi" ? viMap[key] : enMap[key]) ?? role;
}

export function formatGrantSummary(
  role: string,
  moduleCount: number,
  featureCount: number,
  locale: "vi" | "en"
): string {
  const roleText = humanizeAppRole(role, locale);
  if (locale === "vi") {
    return `${roleText} · ${moduleCount} phân hệ · ${featureCount} chức năng`;
  }
  return `${roleText} · ${moduleCount} modules · ${featureCount} features`;
}
