/**
 * Computes WCAG 2.1 contrast ratio between a 6-digit hex color and white (#ffffff).
 */
export function hexContrastOnWhite(hex: string | null | undefined): number | null {
  if (!hex || !/^#[0-9a-fA-F]{6}$/.test(hex.trim())) {
    return null;
  }
  const clean = hex.trim().slice(1);
  const r = parseInt(clean.slice(0, 2), 16) / 255;
  const g = parseInt(clean.slice(2, 4), 16) / 255;
  const b = parseInt(clean.slice(4, 6), 16) / 255;
  const lin = (c: number) => (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
  const lum = 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
  return Number(((1.0 + 0.05) / (lum + 0.05)).toFixed(2));
}

export function isSafeLogoUrl(url: string | null | undefined): boolean {
  if (!url) return false;
  const trimmed = url.trim();
  if (!trimmed || trimmed.length > 512) return false;
  if (trimmed.startsWith("//") || trimmed.includes("\\")) return false;
  return trimmed.startsWith("https://") || trimmed.startsWith("/");
}

export function isSafeHttpUrl(url: string | null | undefined): boolean {
  if (!url) return false;
  const trimmed = url.trim();
  if (!trimmed) return false;
  if (trimmed.startsWith("//") || trimmed.includes("\\")) return false;
  if (trimmed.startsWith("/")) return true;
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === "https:" || parsed.protocol === "http:";
  } catch {
    return false;
  }
}
