import {
  MoonIcon,
  ShieldMarkIcon,
  SunIcon
} from "../components/Icons";
import { QtsBrandMark } from "../components/QtsBrandMark";
import { StatusBadge } from "../components/ui/StatusBadge";
import type { Locale } from "../i18n/messages";

export type LegalDocKind = "terms" | "privacy";

interface LegalDocumentPageProps {
  doc: LegalDocKind;
  locale: Locale;
  theme: "light" | "dark";
  onToggleTheme: () => void;
  onToggleLocale: () => void;
  onSelectDoc: (doc: LegalDocKind) => void;
  onOpenTrust: () => void;
  onBackToPortal: () => void;
}

interface LegalSection {
  id: string;
  heading: string;
  paragraphs: string[];
  bullets?: string[];
}

const TERMS_SECTIONS_VI: LegalSection[] = [
  {
    id: "scope",
    heading: "1. Phạm vi dịch vụ & Cô lập đa doanh nghiệp",
    paragraphs: [
      "Công ty Cổ phần Tập đoàn QTS (QTS Group) cung cấp nền tảng Đăng nhập Một lần Tập trung (QTS Enterprise SSO) và Hệ thống Quản trị Doanh nghiệp (QSystem) theo mô hình SaaS đa doanh nghiệp.",
      "Mỗi Khách hàng Doanh nghiệp được cấp không gian định danh độc lập (Realm riêng trên Keycloak) và lớp cô lập dữ liệu cấp dòng (PostgreSQL Row-Level Security) trên QSystem."
    ],
    bullets: [
      "QTS Group (Superadmin nền tảng): Vận hành hạ tầng, bảo mật nền tảng, khởi tạo đơn vị và kích hoạt gói/phân hệ đã đăng ký.",
      "Khách hàng (Chủ doanh nghiệp & Admin phần mềm): Toàn quyền quản lý tài khoản nhân sự, phân quyền ứng dụng và thu hồi phiên đăng nhập qua chuẩn OpenID Connect Back-Channel Logout 1.0."
    ]
  },
  {
    id: "security",
    heading: "2. An toàn tài khoản & Nghĩa vụ bảo mật",
    paragraphs: [
      "Khách hàng chịu trách nhiệm về tính hợp pháp của hồ sơ nhân sự khởi tạo trên hệ thống, yêu cầu người dùng đổi mật khẩu tạm ngay lần đăng nhập đầu tiên và thu hồi tài khoản kịp thời khi nhân sự nghỉ việc."
    ],
    bullets: [
      "Khuyến nghị và hỗ trợ xác thực đa yếu tố (MFA — TOTP hoặc Passkey / Windows Hello / Touch ID) đối với toàn bộ tài khoản quản trị.",
      "Nghiêm cấm chia sẻ tài khoản quản trị dùng chung, quét lỗ hổng hoặc kiểm thử xâm nhập (pentest) khi chưa có văn bản chấp thuận trước từ QTS Group."
    ]
  },
  {
    id: "sla",
    heading: "3. Cam kết chất lượng dịch vụ (SLA) theo gói hạ tầng",
    paragraphs: [
      "Mức cam kết tính sẵn sàng được áp dụng minh bạch tương ứng với gói hạ tầng thể hiện trong Hợp đồng thương mại:"
    ],
    bullets: [
      "Gói Pilot / Hạ tầng tiêu chuẩn: Vận hành theo nguyên tắc nỗ lực tối đa (Best-Effort, mục tiêu 99,0%–99,5%), sao lưu mã hóa AES-256-CBC hằng ngày (RPO ≤ 24 giờ, RTO 2–4 giờ).",
      "Gói Enterprise Cloud HA: Áp dụng khi triển khai trên cụm dự phòng đa nút (Multi-Node Cloud HA) — cam kết SLA 99,9%/tháng (gián đoạn ngoài kế hoạch tối đa 43,8 phút/tháng), RPO ≤ 5 phút (WAL PITR), RTO ≤ 15 phút.",
      "Bảo trì định kỳ được thông báo trước tối thiểu 48 giờ và thực hiện ngoài giờ hành chính (23:00–05:00 GMT+7)."
    ]
  },
  {
    id: "commercial",
    heading: "4. Gói thương mại, Thời gian ân hạn & Chấm dứt dịch vụ",
    paragraphs: [
      "Quy mô nhân sự, phân hệ được cấp và thời hạn gói được hiển thị trực tiếp trong trang quản trị của Doanh nghiệp."
    ],
    bullets: [
      "Thời gian ân hạn (Grace Period): Mặc định 07 ngày lịch kể từ ngày hết hạn gói để Khách hàng hoàn tất gia hạn không gián đoạn.",
      "Bàn giao & Xóa dữ liệu (Offboarding): Khách hàng có 30 ngày kể từ ngày chấm dứt hợp đồng để xuất toàn bộ Dữ liệu Khách hàng (JSON/CSV/SQL) trước khi dữ liệu vận hành được xóa an toàn, trừ trường hợp thuộc diện Tạm giữ pháp lý (Legal Hold)."
    ]
  },
  {
    id: "ownership",
    heading: "5. Sở hữu dữ liệu, Giới hạn trách nhiệm & Luật áp dụng",
    paragraphs: [
      "Khách hàng giữ toàn quyền sở hữu đối với toàn bộ Dữ liệu Khách hàng. QTS Group tuyệt đối không mua bán, chia sẻ hoặc khai thác dữ liệu khách hàng cho mục đích quảng cáo.",
      "Điều khoản này được điều chỉnh bởi pháp luật nước Cộng hòa Xã hội Chủ nghĩa Việt Nam. Mọi tranh chấp ưu tiên giải quyết bằng thương lượng trong 30 ngày trước khi đưa ra cơ quan tài phán có thẩm quyền tại Việt Nam."
    ]
  }
];

const TERMS_SECTIONS_EN: LegalSection[] = [
  {
    id: "scope",
    heading: "1. Service Scope & Multi-Tenant Isolation",
    paragraphs: [
      "QTS Group provides QTS Enterprise SSO and QSystem as multi-tenant enterprise SaaS services with dedicated Keycloak realms per organization and PostgreSQL Row-Level Security (RLS) isolation on QSystem."
    ],
    bullets: [
      "Platform Superadmin (QTS Group): Infrastructure operations, platform security, unit provisioning, and commercial entitlement activation.",
      "Enterprise Owner & App Admins (Customer): Full authority over workforce accounts, app permissions, and immediate session revocation via OpenID Connect Back-Channel Logout 1.0."
    ]
  },
  {
    id: "security",
    heading: "2. Account Security & Customer Responsibilities",
    paragraphs: [
      "Customers ensure lawful provisioning of workforce records, enforce first-login temporary password changes, and promptly revoke accounts when personnel depart."
    ],
    bullets: [
      "Multi-factor authentication (TOTP or FIDO2 Passkeys / Windows Hello / Touch ID) is supported and recommended for all administrative roles.",
      "Unauthorized penetration testing, rate-limit circumvention, or sharing single admin credentials across multiple individuals is prohibited."
    ]
  },
  {
    id: "sla",
    heading: "3. Transparent Infrastructure SLA Tiers",
    paragraphs: [
      "Service availability commitments align transparently with the contracted deployment topology:"
    ],
    bullets: [
      "Pilot / Standard Tier: Best-Effort target (99.0%–99.5%), daily AES-256-CBC encrypted off-site backups (RPO ≤ 24h, RTO 2–4h).",
      "Enterprise Cloud HA Tier: Multi-Node Cloud HA deployment — 99.9% monthly SLA (≤ 43.8 minutes unplanned downtime/month), RPO ≤ 5 minutes (WAL PITR), RTO ≤ 15 minutes.",
      "Scheduled maintenance is announced at least 48 hours in advance during off-peak hours (23:00–05:00 GMT+7)."
    ]
  },
  {
    id: "commercial",
    heading: "4. Commercial Lifecycle, Grace Period & Offboarding",
    paragraphs: [
      "Active seat quotas, granted modules, and renewal dates are visible transparently inside the Enterprise Governance console."
    ],
    bullets: [
      "Grace Period: Default 7 calendar days after plan expiration before read-only restriction.",
      "Data Export & Deletion: Customers have 30 days after termination to export all data in machine-readable formats before operational deletion (subject to active Legal Hold orders)."
    ]
  },
  {
    id: "ownership",
    heading: "5. Data Ownership & Governing Law",
    paragraphs: [
      "Customers retain 100% ownership of Customer Data. QTS Group never sells or monetizes customer records. These terms are governed by the laws of the Socialist Republic of Vietnam."
    ]
  }
];

const PRIVACY_SECTIONS_VI: LegalSection[] = [
  {
    id: "roles",
    heading: "1. Căn cứ pháp lý & Phân định vai trò (Nghị định 13/2023/NĐ-CP)",
    paragraphs: [
      "Chính sách này tuân thủ Nghị định số 13/2023/NĐ-CP ngày 17/04/2023 của Chính phủ về bảo vệ dữ liệu cá nhân."
    ],
    bullets: [
      "Khách hàng Doanh nghiệp là Bên Kiểm soát dữ liệu cá nhân đối với hồ sơ nhân sự của tổ chức mình.",
      "QTS Group là Bên Xử lý dữ liệu cá nhân khi vận hành xác thực SSO, đồng bộ phân quyền và lưu trữ nghiệp vụ QSystem theo Hợp đồng và Phụ lục DPA ký kết với Khách hàng."
    ]
  },
  {
    id: "categories",
    heading: "2. Danh mục Dữ liệu Cá nhân được xử lý",
    paragraphs: [
      "Hệ thống chỉ thu thập và xử lý tối thiểu các trường dữ liệu cần thiết phục vụ định danh, phân quyền và nghiệp vụ doanh nghiệp:"
    ],
    bullets: [
      "Dữ liệu cá nhân cơ bản: Họ tên, email công việc, tên đăng nhập, mã nhân viên, đơn vị/phòng ban, chức danh, danh sách ứng dụng được cấp quyền, địa chỉ IP và nhật ký xác thực (Audit Log).",
      "Dữ liệu xác thực mạnh & dữ liệu nhạy cảm: Mật khẩu chỉ lưu dạng mã băm một chiều (Argon2/PBKDF2). Xác thực Passkey (Windows Hello / Touch ID / FIDO2) chỉ lưu khóa công khai mật mã tại máy chủ — tuyệt đối KHÔNG thu thập hay lưu trữ dữ liệu sinh trắc học thô (vân tay, khuôn mặt).",
      "Dữ liệu HRM/lương trên QSystem (chỉ khi doanh nghiệp kích hoạt phân hệ tương ứng) được cô lập hoàn toàn theo từng tổ chức."
    ]
  },
  {
    id: "controls",
    heading: "3. Biện pháp kỹ thuật bảo vệ dữ liệu cá nhân",
    paragraphs: [
      "QTS Group áp dụng bảo mật nhiều lớp xuyên suốt toàn bộ vòng đời dữ liệu:"
    ],
    bullets: [
      "Mã hóa truyền tải TLS 1.2/1.3 & HSTS; cô lập đa doanh nghiệp bằng Keycloak Realm riêng và PostgreSQL Row-Level Security.",
      "Quản lý bí mật ứng dụng tập trung trên HashiCorp Vault (Raft storage); bắt buộc xác thực bước tăng cường (Step-Up MFA LoA-2) và duyệt 4-mắt cho thao tác nhạy cảm.",
      "Sao lưu tự động hằng ngày có mã hóa AES-256-CBC (PBKDF2) lưu dự phòng ngoại tuyến; công cụ theo dõi lỗi (Sentry) cấu hình cứng send-default-pii: false để không rò rỉ dữ liệu cá nhân."
    ]
  },
  {
    id: "rights",
    heading: "4. Quyền của Chủ thể dữ liệu & Thời hạn thực hiện (72 giờ)",
    paragraphs: [
      "Chủ thể dữ liệu có đầy đủ các quyền theo Điều 9 Nghị định 13/2023/NĐ-CP: quyền được biết, đồng ý hoặc rút lại sự đồng ý, truy cập/chỉnh sửa, yêu cầu xóa, hạn chế hoặc phản đối xử lý và yêu cầu cung cấp dữ liệu cá nhân.",
      "QTS Group phối hợp với Khách hàng Doanh nghiệp (Bên Kiểm soát) hỗ trợ kỹ thuật để giải quyết yêu cầu hợp lệ của chủ thể dữ liệu trong thời hạn 72 giờ kể từ khi tiếp nhận."
    ]
  },
  {
    id: "breach",
    heading: "5. Thông báo Vi phạm Bảo vệ Dữ liệu Cá nhân (Điều 23 NĐ 13/2023/NĐ-CP)",
    paragraphs: [
      "Khi phát hiện sự cố an ninh ảnh hưởng đến dữ liệu cá nhân, QTS Group lập tức kích hoạt quy trình cô lập, thu hồi phiên/token và xoay khóa bí mật."
    ],
    bullets: [
      "Thông báo sơ bộ cho Khách hàng Doanh nghiệp trong vòng tối đa 24 giờ kể từ khi xác nhận sự cố.",
      "Phối hợp lập và gửi Thông báo vi phạm theo Mẫu số 03 tới Cục An ninh mạng và phòng, chống tội phạm sử dụng công nghệ cao (A05) — Bộ Công An trong thời hạn không quá 72 giờ theo Điều 23 Nghị định 13/2023/NĐ-CP."
    ]
  },
  {
    id: "retention",
    heading: "6. Thời gian lưu trữ, Xóa dữ liệu & Liên hệ DPO",
    paragraphs: [
      "Dữ liệu được lưu trữ trong thời hạn Hợp đồng còn hiệu lực và bị xóa khỏi hệ thống vận hành trong vòng 30 ngày sau thời hạn bàn giao (trừ trường hợp có yêu cầu Tạm giữ pháp lý — Legal Hold). Các bản sao lưu mã hóa tự động hết hạn và hủy theo chu kỳ tối đa 30 ngày.",
      "Đầu mối Bộ phận Bảo vệ Dữ liệu Cá nhân & An toàn Thông tin (QTS Group): security@qtsgroup.vn"
    ]
  }
];

const PRIVACY_SECTIONS_EN: LegalSection[] = [
  {
    id: "roles",
    heading: "1. Legal Basis & Roles (Vietnam Decree 13/2023/ND-CP)",
    paragraphs: [
      "This policy aligns with Vietnam Government Decree No. 13/2023/ND-CP on Personal Data Protection."
    ],
    bullets: [
      "Enterprise Customer acts as Data Controller for its workforce directory and operational records.",
      "QTS Group acts as Data Processor operating SSO authentication, entitlement synchronization, and QSystem hosting under the Service Agreement and B2B DPA."
    ]
  },
  {
    id: "categories",
    heading: "2. Categories of Personal Data Processed",
    paragraphs: [
      "Only data strictly required for enterprise authentication, authorization, and subscribed QSystem modules is processed:"
    ],
    bullets: [
      "Basic personal data: Full name, work email, username, employee code, unit/department, job title, app entitlements, login IP, and security audit logs.",
      "Authentication credentials: Passwords are stored strictly as one-way hashes (Argon2/PBKDF2). FIDO2 Passkeys (Windows Hello / Touch ID) store only public keys on QTS servers — raw biometrics are NEVER collected or stored."
    ]
  },
  {
    id: "controls",
    heading: "3. Technical & Organizational Safeguards",
    paragraphs: [
      "QTS Group enforces defense-in-depth security across the entire data lifecycle:"
    ],
    bullets: [
      "HTTPS TLS 1.2/1.3 & HSTS everywhere; strict tenant isolation via per-tenant Keycloak realms and PostgreSQL Row-Level Security.",
      "Centralized secrets in HashiCorp Vault (Raft storage), Step-Up MFA (LoA-2) and 4-eyes approval for sensitive governance actions.",
      "Daily AES-256-CBC (PBKDF2) encrypted off-site backups and error telemetry hardened with send-default-pii: false."
    ]
  },
  {
    id: "rights",
    heading: "4. Data Subject Rights (72-Hour Fulfillment)",
    paragraphs: [
      "Data subjects retain full statutory rights under Article 9 of Decree 13/2023/ND-CP (notice, consent/withdrawal, access, rectification, erasure, restriction, objection, and portability). QTS Group supports Enterprise Controllers to fulfill verified requests within 72 hours."
    ]
  },
  {
    id: "breach",
    heading: "5. Personal Data Breach Notification (Article 23)",
    paragraphs: [
      "Upon confirming a personal data breach, QTS Group isolates impacted components, revokes compromised sessions, notifies the Enterprise Customer within 24 hours, and supports statutory Form 03 breach notification to Department A05 (Ministry of Public Security) within 72 hours."
    ]
  },
  {
    id: "retention",
    heading: "6. Retention, Deletion & DPO Contact",
    paragraphs: [
      "Operational data is deleted within 30 days after contract offboarding (unless subject to Legal Hold), and encrypted backups expire within 30 days. Security & DPO contact: security@qtsgroup.vn"
    ]
  }
];

export function LegalDocumentPage({
  doc,
  locale,
  theme,
  onToggleTheme,
  onToggleLocale,
  onSelectDoc,
  onOpenTrust,
  onBackToPortal
}: LegalDocumentPageProps) {
  const isVi = locale === "vi";
  const isTerms = doc === "terms";
  const sections = isTerms
    ? isVi
      ? TERMS_SECTIONS_VI
      : TERMS_SECTIONS_EN
    : isVi
      ? PRIVACY_SECTIONS_VI
      : PRIVACY_SECTIONS_EN;

  return (
    <div
      data-testid="public-legal-page"
      data-legal-doc={doc}
      className="min-h-[100dvh] bg-[var(--surface-canvas)] text-[var(--text-body)]"
    >
      <header className="sticky top-0 z-20 border-b border-[var(--border-subtle)] bg-[var(--surface-chrome)] backdrop-blur-md">
        <div className="mx-auto flex max-w-[960px] flex-wrap items-center justify-between gap-3 px-4 py-3 sm:px-6">
          <div className="flex min-w-0 items-center gap-2.5">
            <QtsBrandMark size={32} />
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold tracking-tight text-[var(--text-primary)]">
                {isVi ? "Pháp lý & Tuân thủ QTS SSO" : "QTS SSO Legal & Compliance"}
              </div>
              <div className="truncate text-xs text-[var(--text-secondary)]">
                {isVi
                  ? "Điều khoản dịch vụ & Nghị định 13/2023/NĐ-CP"
                  : "Terms of Service & Decree 13/2023/ND-CP"}
              </div>
            </div>
          </div>
          <div className="flex shrink-0 items-center gap-1.5 sm:gap-2">
            <button
              type="button"
              onClick={onOpenTrust}
              className="wm-btn-secondary hidden h-9 px-3 text-xs sm:inline-flex"
            >
              {isVi ? "Trạng thái hệ thống" : "System status"}
            </button>
            <button
              type="button"
              onClick={onToggleTheme}
              aria-label={theme === "light" ? "Dark theme" : "Light theme"}
              className="wm-btn-secondary h-9 w-9 p-0"
            >
              {theme === "light" ? <MoonIcon className="h-4 w-4" /> : <SunIcon className="h-4 w-4" />}
            </button>
            <button
              type="button"
              data-testid="legal-locale-btn"
              onClick={onToggleLocale}
              className="wm-btn-secondary h-9 px-2.5 text-xs font-semibold"
            >
              {isVi ? "EN" : "VI"}
            </button>
            <button
              type="button"
              data-testid="legal-back-portal-btn"
              onClick={onBackToPortal}
              className="wm-btn-primary h-9 px-3.5 text-xs"
            >
              {isVi ? "Đăng nhập" : "Sign in"}
            </button>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-[960px] space-y-6 px-4 py-6 sm:space-y-7 sm:px-6 sm:py-10">
        {/* Document switcher */}
        <nav
          aria-label={isVi ? "Tài liệu pháp lý" : "Legal documents"}
          className="inline-flex flex-wrap gap-1.5 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-inset)] p-1"
        >
          <button
            type="button"
            data-testid="legal-tab-terms"
            aria-current={isTerms ? "page" : undefined}
            onClick={() => onSelectDoc("terms")}
            className={`cursor-pointer rounded-lg border-0 px-3.5 py-2 text-xs font-semibold transition-colors ${
              isTerms
                ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-xs"
                : "bg-transparent text-[var(--text-secondary)] hover:text-[var(--text-primary)]"
            }`}
          >
            {isVi ? "Điều khoản sử dụng" : "Terms of Service"}
          </button>
          <button
            type="button"
            data-testid="legal-tab-privacy"
            aria-current={!isTerms ? "page" : undefined}
            onClick={() => onSelectDoc("privacy")}
            className={`cursor-pointer rounded-lg border-0 px-3.5 py-2 text-xs font-semibold transition-colors ${
              !isTerms
                ? "bg-[var(--surface-elevated)] text-[var(--text-primary)] shadow-xs"
                : "bg-transparent text-[var(--text-secondary)] hover:text-[var(--text-primary)]"
            }`}
          >
            {isVi
              ? "Bảo vệ dữ liệu cá nhân (NĐ 13/2023/NĐ-CP)"
              : "Personal Data Protection (Decree 13)"}
          </button>
        </nav>

        {/* Hero summary card */}
        <section className="wm-card p-5 sm:p-7 space-y-3">
          <div className="flex flex-wrap items-center gap-2">
            <StatusBadge
              tone="blue"
              label={
                isTerms
                  ? isVi
                    ? "Phiên bản 1.0 · SaaS Doanh nghiệp"
                    : "Version 1.0 · Enterprise SaaS"
                  : isVi
                    ? "Tuân thủ Nghị định 13/2023/NĐ-CP"
                    : "Decree 13/2023/ND-CP Aligned"
              }
            />
            <StatusBadge
              tone="green"
              dot
              label={isVi ? "Áp dụng cho QTS SSO & QSystem" : "Applies to QTS SSO & QSystem"}
            />
          </div>
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {isTerms
              ? isVi
                ? "Điều khoản sử dụng dịch vụ QTS SSO & QSystem"
                : "QTS SSO & QSystem Terms of Service"
              : isVi
                ? "Chính sách bảo vệ dữ liệu cá nhân (Nghị định 13/2023/NĐ-CP)"
                : "Personal Data Protection Policy (Decree 13/2023/ND-CP)"}
          </h1>
          <p className="m-0 text-xs sm:text-sm leading-relaxed text-[var(--text-secondary)]">
            {isVi
              ? "Áp dụng cho tổ chức, quản trị viên và người dùng sử dụng nền tảng đăng nhập tập trung QTS Enterprise SSO (sso.qtsgroup.vn) cùng các phân hệ tích hợp QSystem. Hợp đồng thương mại B2B đi kèm Phụ lục Thỏa thuận Xử lý Dữ liệu (DPA) chi tiết."
              : "Applies to organizations, administrators, and workforce users accessing QTS Enterprise SSO (sso.qtsgroup.vn) and connected QSystem modules. Commercial B2B contracts include a full Data Processing Agreement (DPA)."}
          </p>
        </section>

        {/* Structured legal sections */}
        <div className="space-y-4">
          {sections.map((section) => (
            <article key={section.id} className="wm-card p-5 sm:p-6 space-y-3">
              <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                {section.heading}
              </h2>
              {section.paragraphs.map((p, idx) => (
                <p
                  key={idx}
                  className="m-0 text-sm leading-relaxed text-[var(--text-secondary)]"
                >
                  {p}
                </p>
              ))}
              {section.bullets && section.bullets.length > 0 && (
                <ul className="m-0 list-disc space-y-2 pl-5 text-sm leading-relaxed text-[var(--text-secondary)]">
                  {section.bullets.map((b, idx) => (
                    <li key={idx}>{b}</li>
                  ))}
                </ul>
              )}
            </article>
          ))}
        </div>

        {/* Footer compliance note */}
        <footer className="wm-card flex flex-wrap items-center justify-between gap-3 p-4 sm:px-6 text-xs text-[var(--text-secondary)]">
          <div className="flex items-center gap-2">
            <ShieldMarkIcon className="h-4 w-4 shrink-0 text-[var(--accent-primary)]" />
            <span>
              {isVi
                ? "Liên hệ Bộ phận An toàn Thông tin & DPO (QTS Group): security@qtsgroup.vn"
                : "QTS Group Security & DPO Contact: security@qtsgroup.vn"}
            </span>
          </div>
          <div className="flex flex-wrap items-center gap-3">
            <a
              href="/trust"
              onClick={(e) => {
                e.preventDefault();
                onOpenTrust();
              }}
              className="font-medium text-[var(--accent-primary)] no-underline hover:underline"
            >
              {isVi ? "Trạng thái hệ thống" : "System status"}
            </a>
            <span aria-hidden="true">·</span>
            <a
              href={isTerms ? "/legal/privacy" : "/legal/terms"}
              onClick={(e) => {
                e.preventDefault();
                onSelectDoc(isTerms ? "privacy" : "terms");
              }}
              className="font-medium text-[var(--accent-primary)] no-underline hover:underline"
            >
              {isTerms
                ? isVi
                  ? "Xem Chính sách bảo vệ dữ liệu NĐ 13"
                  : "View Privacy Policy (Decree 13)"
                : isVi
                  ? "Xem Điều khoản sử dụng"
                  : "View Terms of Service"}
            </a>
          </div>
        </footer>
      </main>
    </div>
  );
}
