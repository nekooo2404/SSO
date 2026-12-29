export interface ThemeTokenSet {
  mode: "light" | "dark";
  surfaceCanvas: string;
  surfaceShell: string;
  surfaceCard: string;
  surfaceControl: string;
  surfaceInset: string;
  textPrimary: string;
  textBody: string;
  textSecondary: string;
  textControl: string;
  navText: string;
  accentPrimary: string;
  accentTextOnPrimary: string;
  semGreenText: string;
  semGreenBg: string;
  semAmberText: string;
  semAmberBg: string;
  semRedText: string;
  semRedBg: string;
}

export const LIGHT_TOKENS: ThemeTokenSet = {
  mode: "light",
  surfaceCanvas: "#F5F7FA",
  surfaceShell: "#FFFFFF",
  surfaceCard: "#FFFFFF",
  surfaceControl: "#FFFFFF",
  surfaceInset: "#EFF3F8",
  textPrimary: "#17253C",
  textBody: "#1E293B",
  textSecondary: "#465972",
  textControl: "#17253C",
  navText: "#334155",
  accentPrimary: "#1D4ED8",
  accentTextOnPrimary: "#FFFFFF",
  semGreenText: "#07664D",
  semGreenBg: "#ECFDF5",
  semAmberText: "#8B4C08",
  semAmberBg: "#FFFBEB",
  semRedText: "#AC2D28",
  semRedBg: "#FEF2F2"
};

export const DARK_TOKENS: ThemeTokenSet = {
  mode: "dark",
  surfaceCanvas: "#0B111C",
  surfaceShell: "#0F172A",
  surfaceCard: "#131C2E",
  surfaceControl: "#1E293B",
  surfaceInset: "#0E1624",
  textPrimary: "#F8FAFC",
  textBody: "#E2E8F0",
  textSecondary: "#B0C0D4",
  textControl: "#E2E8F0",
  navText: "#CBD5E1",
  accentPrimary: "#2563EB",
  accentTextOnPrimary: "#FFFFFF",
  semGreenText: "#86EFAC",
  semGreenBg: "#0D2B22",
  semAmberText: "#FCD34D",
  semAmberBg: "#2E210C",
  semRedText: "#FCA5A5",
  semRedBg: "#331418"
};

function parseHexRgb(hex: string): [number, number, number] {
  const clean = hex.trim().replace(/^#/, "");
  const full =
    clean.length === 3
      ? clean
          .split("")
          .map((c) => c + c)
          .join("")
      : clean;
  if (!/^[0-9a-fA-F]{6}$/.test(full)) {
    throw new Error(`Invalid hex color: ${hex}`);
  }
  return [
    parseInt(full.slice(0, 2), 16),
    parseInt(full.slice(2, 4), 16),
    parseInt(full.slice(4, 6), 16)
  ];
}

function relativeLuminance(hex: string): number {
  const [r, g, b] = parseHexRgb(hex).map((v) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function contrastRatio(foregroundHex: string, backgroundHex: string): number {
  const l1 = relativeLuminance(foregroundHex);
  const l2 = relativeLuminance(backgroundHex);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return Math.round(((lighter + 0.05) / (darker + 0.05)) * 100) / 100;
}

export interface ContrastCheckResult {
  pair: string;
  ratio: number;
  required: number;
  pass: boolean;
}

export function verifyThemeContrastPairs(tokens: ThemeTokenSet): ContrastCheckResult[] {
  const checks: Array<[string, string, string, number]> = [
    ["textPrimary on surfaceCanvas", tokens.textPrimary, tokens.surfaceCanvas, 4.5],
    ["textBody on surfaceCard", tokens.textBody, tokens.surfaceCard, 4.5],
    ["textSecondary on surfaceCard", tokens.textSecondary, tokens.surfaceCard, 4.5],
    ["textControl on surfaceControl", tokens.textControl, tokens.surfaceControl, 4.5],
    ["navText on surfaceShell", tokens.navText, tokens.surfaceShell, 4.5],
    ["accentTextOnPrimary on accentPrimary", tokens.accentTextOnPrimary, tokens.accentPrimary, 4.5],
    ["semGreenText on semGreenBg", tokens.semGreenText, tokens.semGreenBg, 4.5],
    ["semAmberText on semAmberBg", tokens.semAmberText, tokens.semAmberBg, 4.5],
    ["semRedText on semRedBg", tokens.semRedText, tokens.semRedBg, 4.5]
  ];
  return checks.map(([pair, fg, bg, required]) => {
    const ratio = contrastRatio(fg, bg);
    return { pair, ratio, required, pass: ratio >= required };
  });
}
