import type { AdminMeResponse } from "../api/types";
import type { Locale } from "../i18n/messages";

export type NavSection =
  | "launcher"
  | "dashboard"
  | "approvals"
  | "tenants"
  | "my-unit"
  | "unit-detail"
  | "users"
  | "apps"
  | "sync"
  | "audit"
  | "security";

export type UnitDetailTab = "overview" | "packages" | "branding" | "integrations";

export interface ParsedRoute {
  section: NavSection;
  tenantId?: string;
  unitTab?: UnitDetailTab;
}

export interface NavItemSpec {
  key: Exclude<NavSection, "unit-detail">;
  label: string;
  hash: string;
  priorityMobile?: boolean;
}

export interface NavGroupSpec {
  id: string;
  heading: string;
  items: NavItemSpec[];
}

const VALID_UNIT_TABS: readonly UnitDetailTab[] = [
  "overview",
  "packages",
  "branding",
  "integrations"
];

export function buildNavigationGroups(
  user: AdminMeResponse | null,
  locale: Locale
): NavGroupSpec[] {
  const isVi = locale === "vi";
  if (!user) {
    return [];
  }
  const isEndUser = user.persona === "EMPLOYEE" || user.persona === "APP_ADMIN";
  if (isEndUser) {
    return [
      {
        id: "workspace",
        heading: isVi ? "Không gian làm việc" : "Workspace",
        items: [
          {
            key: "launcher",
            label: isVi ? "Ứng dụng của tôi" : "My Apps",
            hash: "#/launcher",
            priorityMobile: true
          },
          {
            key: "security",
            label: isVi ? "Bảo mật cá nhân" : "My Security",
            hash: "#/security",
            priorityMobile: true
          }
        ]
      }
    ];
  }

  if (user.global) {
    return [
      {
        id: "operations",
        heading: isVi ? "Vận hành" : "Operations",
        items: [
          {
            key: "dashboard",
            label: isVi ? "Tổng quan" : "Overview",
            hash: "#/dashboard",
            priorityMobile: true
          },
          {
            key: "approvals",
            label: isVi ? "Phê duyệt" : "Approvals",
            hash: "#/approvals",
            priorityMobile: true
          }
        ]
      },
      {
        id: "management",
        heading: isVi ? "Quản lý" : "Management",
        items: [
          {
            key: "tenants",
            label: isVi ? "Đơn vị" : "Units",
            hash: "#/tenants",
            priorityMobile: true
          },
          {
            key: "users",
            label: isVi ? "Nhân sự và tài khoản" : "People & Accounts",
            hash: "#/users",
            priorityMobile: true
          },
          {
            key: "apps",
            label: isVi ? "Ứng dụng kết nối" : "Connected Apps",
            hash: "#/apps"
          }
        ]
      },
      {
        id: "observability",
        heading: isVi ? "Giám sát & Cá nhân" : "Observability & Personal",
        items: [
          {
            key: "sync",
            label: isVi ? "Đồng bộ" : "Sync",
            hash: "#/sync"
          },
          {
            key: "audit",
            label: isVi ? "Nhật ký hoạt động" : "Activity Log",
            hash: "#/audit"
          },
          {
            key: "security",
            label: isVi ? "Bảo mật cá nhân" : "My Security",
            hash: "#/security"
          }
        ]
      }
    ];
  }

  // Company Owner / Tenant Admin: scoped directly to their own unit
  const myUnitHash = user.tenantId ? `#/tenants/${encodeURIComponent(user.tenantId)}/overview` : "#/my-unit";
  return [
    {
      id: "enterprise",
      heading: isVi ? "Doanh nghiệp" : "Enterprise",
      items: [
        {
          key: "launcher",
          label: isVi ? "Ứng dụng của tôi" : "My Apps",
          hash: "#/launcher",
          priorityMobile: true
        },
        {
          key: "my-unit",
          label: isVi ? "Đơn vị của tôi" : "My Unit",
          hash: myUnitHash,
          priorityMobile: true
        },
        {
          key: "users",
          label: isVi ? "Nhân sự và tài khoản" : "People & Accounts",
          hash: "#/users",
          priorityMobile: true
        },
        {
          key: "approvals",
          label: isVi ? "Phê duyệt" : "Approvals",
          hash: "#/approvals",
          priorityMobile: true
        },
        {
          key: "security",
          label: isVi ? "Bảo mật cá nhân" : "My Security",
          hash: "#/security"
        }
      ]
    }
  ];
}

export function parseHashRoute(rawHash: string, user: AdminMeResponse | null): ParsedRoute {
  const cleaned = rawHash.replace(/^#\/?/, "").split("?")[0].trim();
  const segments = cleaned.split("/").filter(Boolean);
  const head = segments[0] ?? "";

  const isEndUser = user?.persona === "EMPLOYEE" || user?.persona === "APP_ADMIN";
  if (isEndUser) {
    return head === "security" ? { section: "security" } : { section: "launcher" };
  }

  // Legacy #/governance redirect -> Unit Detail (Packages tab)
  if (head === "governance") {
    if (user?.tenantId) {
      return { section: "unit-detail", tenantId: user.tenantId, unitTab: "packages" };
    }
    return { section: "tenants" };
  }

  if (head === "my-unit") {
    if (user?.tenantId) {
      return { section: "unit-detail", tenantId: user.tenantId, unitTab: "overview" };
    }
    return { section: user?.global ? "tenants" : "launcher" };
  }

  if (head === "tenants" && segments.length >= 2) {
    const requestedTenantId = decodeURIComponent(segments[1]);
    const rawTab = segments[2] as UnitDetailTab | undefined;
    const unitTab: UnitDetailTab =
      rawTab && (VALID_UNIT_TABS as readonly string[]).includes(rawTab) ? rawTab : "overview";
    // Enforce tenant scope for non-global admins
    if (user && !user.global && user.tenantId) {
      return { section: "unit-detail", tenantId: user.tenantId, unitTab };
    }
    return { section: "unit-detail", tenantId: requestedTenantId, unitTab };
  }

  if (user && !user.global) {
    if (head === "launcher") return { section: "launcher" };
    if (head === "users") return { section: "users" };
    if (head === "approvals") return { section: "approvals" };
    if (head === "security") return { section: "security" };
    if (user.tenantId) {
      return { section: "unit-detail", tenantId: user.tenantId, unitTab: "overview" };
    }
    return { section: "launcher" };
  }

  switch (head) {
    case "dashboard":
      return { section: "dashboard" };
    case "approvals":
      return { section: "approvals" };
    case "tenants":
      return { section: "tenants" };
    case "users":
      return { section: "users" };
    case "apps":
      return { section: "apps" };
    case "sync":
      return { section: "sync" };
    case "audit":
      return { section: "audit" };
    case "security":
      return { section: "security" };
    case "launcher":
      return { section: "launcher" };
    default:
      return { section: "dashboard" };
  }
}

export function buildUnitDetailHash(tenantId: string, tab: UnitDetailTab = "overview"): string {
  return `#/tenants/${encodeURIComponent(tenantId)}/${tab}`;
}
