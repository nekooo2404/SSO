import type { Locale } from "../i18n/messages";

const RESERVED_SLUGS = new Set(["master", "platform"]);
const LEGAL_PREFIX_PATTERN =
  /^(?:cong\s+ty\s+(?:tnhh\s+|co\s+phan\s+|cp\s+|trach\s+nhiem\s+huu\s+han\s+)?(?:mtv\s+|tm\s*[-&]?\s*dv\s+|thuong\s+mai\s+(?:va\s+)?dich\s+vu\s+)?|tap\s+doan\s+|cty\s+(?:tnhh\s+|cp\s+)?|tnhh\s+|co\s+phan\s+)/i;

/**
 * Strips Vietnamese diacritics and turns a company display name into a clean URL/login unit code.
 * Example: "Công ty TNHH Minh Anh" -> "minh-anh", "Công ty Cổ phần QTS" -> "qts".
 */
export function suggestUnitSlug(displayName: string): string {
  const ascii = displayName
    .replace(/[đĐ]/g, "d")
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .toLowerCase()
    .trim();

  if (!ascii) {
    return "";
  }

  const stripped = ascii.replace(LEGAL_PREFIX_PATTERN, "").trim();
  const base = stripped.length >= 2 ? stripped : ascii;

  let slug = base
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 48)
    .replace(/-+$/g, "");

  if (slug.length < 2) {
    slug = ascii
      .replace(/[^a-z0-9]+/g, "-")
      .replace(/^-+|-+$/g, "")
      .slice(0, 48)
      .replace(/-+$/g, "");
  }

  if (!slug || slug.length < 2 || RESERVED_SLUGS.has(slug)) {
    return "";
  }
  return slug;
}

/**
 * Splits a natural Vietnamese full name into { lastName, firstName }.
 * Example: "Nguyễn Văn An" -> { lastName: "Nguyễn Văn", firstName: "An" }.
 */
export function splitVietnameseFullName(fullName: string): {
  lastName: string;
  firstName: string;
} {
  const parts = fullName.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) {
    return { lastName: "", firstName: "" };
  }
  if (parts.length === 1) {
    return { lastName: parts[0], firstName: parts[0] };
  }
  return {
    lastName: parts.slice(0, -1).join(" "),
    firstName: parts[parts.length - 1]
  };
}

/**
 * Derives a clean default username from an email address (e.g. "an.nv@minhanh.vn" -> "an.nv").
 */
export function deriveUsernameFromEmail(email: string): string {
  const trimmed = email.trim().toLowerCase();
  const atIdx = trimmed.indexOf("@");
  const local = (atIdx > 0 ? trimmed.slice(0, atIdx) : trimmed).replace(/[^a-z0-9._-]/g, "");
  return local || "owner";
}

export interface IssuedCredentialsInfo {
  fullName: string;
  email: string;
  unitSlug: string;
  unitName?: string;
  tempPassword: string;
  roleLabel?: string;
}

/**
 * Builds a ready-to-send onboarding message (Zalo / Email / Teams) with login URL, unit code,
 * email, and one-time temporary password.
 */
export function formatCredentialsHandoffMessage(
  info: IssuedCredentialsInfo,
  locale: Locale,
  loginOrigin?: string
): string {
  const origin =
    loginOrigin ?? (typeof window !== "undefined" ? window.location.origin : "https://sso.qtsgroup.vn");
  const unitDisplay = info.unitName ? `${info.unitName} (${info.unitSlug})` : info.unitSlug;

  if (locale === "vi") {
    return [
      `Thông tin đăng nhập QTS SSO — ${unitDisplay}:`,
      `• Đường dẫn đăng nhập: ${origin}`,
      `• Mã đơn vị: ${info.unitSlug}`,
      `• Email: ${info.email}`,
      `• Mật khẩu tạm: ${info.tempPassword}`,
      `(Vui lòng đổi mật khẩu mới ngay ở lần đăng nhập đầu tiên)`
    ].join("\n");
  }

  return [
    `QTS SSO Sign-in Credentials — ${unitDisplay}:`,
    `• Sign-in URL: ${origin}`,
    `• Unit ID: ${info.unitSlug}`,
    `• Email: ${info.email}`,
    `• Temporary password: ${info.tempPassword}`,
    `(You will be asked to set a new password on your first sign-in)`
  ].join("\n");
}
