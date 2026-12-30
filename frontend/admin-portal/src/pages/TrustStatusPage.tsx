import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { ServiceHealthItem, TrustStatusResponse } from "../api/types";
import {
  MoonIcon,
  RefreshArrowsIcon,
  ShieldMarkIcon,
  SunIcon
} from "../components/Icons";
import { QtsBrandMark } from "../components/QtsBrandMark";
import { StatusBadge } from "../components/ui/StatusBadge";
import { formatVietnamDateTime } from "../domain/audit";
import type { Locale } from "../i18n/messages";

interface TrustStatusPageProps {
  locale: Locale;
  theme: "light" | "dark";
  onToggleTheme: () => void;
  onToggleLocale: () => void;
  onBackToPortal: () => void;
  onOpenLegal?: (doc: "terms" | "privacy") => void;
}

export function TrustStatusPage({
  locale,
  theme,
  onToggleTheme,
  onToggleLocale,
  onBackToPortal,
  onOpenLegal
}: TrustStatusPageProps) {
  const isVi = locale === "vi";
  const [data, setData] = useState<TrustStatusResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await apiClient.getPublicTrustStatus(locale);
      setData(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load status");
    } finally {
      setLoading(false);
    }
  }, [locale]);

  useEffect(() => {
    void load();
  }, [load]);

  const isInitialLoading = loading && !data;
  const isOperational = data?.overallStatus === "OPERATIONAL";
  const checkedAtLabel = formatVietnamDateTime(data?.checkedAt);

  const groupedServices = (() => {
    const list = data?.services ?? [];
    const groups: Array<{ id: string; title: string; items: ServiceHealthItem[] }> = [
      {
        id: "SIGN_IN",
        title: isVi ? "Đăng nhập" : "Sign-in",
        items: list.filter((s) => s.impactGroup === "SIGN_IN" || s.code === "keycloak" || s.code === "gateway")
      },
      {
        id: "AUTHENTICATION",
        title: isVi ? "Xác thực & Lưu trữ khóa" : "Authentication & Keys",
        items: list.filter((s) => s.impactGroup === "AUTHENTICATION" || s.code === "postgres" || s.code === "vault")
      },
      {
        id: "SYNC",
        title: isVi ? "Đồng bộ ứng dụng" : "Application Sync",
        items: list.filter((s) => s.impactGroup === "SYNC" || s.code === "sync")
      }
    ];
    return groups.filter((g) => g.items.length > 0);
  })();

  return (
    <div
      data-testid="public-trust-page"
      className="min-h-[100dvh] bg-[var(--surface-canvas)] text-[var(--text-body)]"
    >
      <header className="sticky top-0 z-20 border-b border-[var(--border-subtle)] bg-[var(--surface-chrome)] backdrop-blur-md">
        <div className="mx-auto flex max-w-[1040px] flex-wrap items-center justify-between gap-3 px-4 py-3 sm:px-6">
          <div className="flex min-w-0 items-center gap-2.5">
            <QtsBrandMark size={32} />
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold tracking-tight text-[var(--text-primary)]">
                {isVi ? "Trạng thái QTS SSO" : "QTS SSO Status"}
              </div>
              <div className="truncate text-xs text-[var(--text-secondary)]">
                {isVi ? "Tình trạng đăng nhập & bảo mật" : "Live status & security"}
              </div>
            </div>
          </div>
          <div className="flex shrink-0 items-center gap-1.5 sm:gap-2">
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
              onClick={onToggleLocale}
              className="wm-btn-secondary h-9 px-2.5 text-xs font-semibold"
            >
              {isVi ? "EN" : "VI"}
            </button>
            <button
              type="button"
              data-testid="trust-back-portal-btn"
              onClick={onBackToPortal}
              className="wm-btn-primary h-9 px-3.5 text-xs"
            >
              {isVi ? "Đăng nhập lại" : "Back to Sign in"}
            </button>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-[1040px] space-y-6 px-4 py-6 sm:space-y-8 sm:px-6 sm:py-10">
        {error && (
          <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
            {error}
          </div>
        )}

        {/* Operational verdict hero */}
        <section
          className={`wm-card p-5 sm:p-7 border ${
            isInitialLoading
              ? "border-[var(--border-subtle)]"
              : isOperational
                ? "border-[var(--sem-green-border)]"
                : "border-[var(--sem-amber-border)]"
          }`}
        >
          <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
            <div className="space-y-2 min-w-0">
              <StatusBadge
                tone={isInitialLoading ? "neutral" : isOperational ? "green" : "amber"}
                dot
                label={
                  isInitialLoading
                    ? isVi
                      ? "Đang kiểm tra trạng thái..."
                      : "Checking live status..."
                    : isOperational
                      ? isVi
                        ? "Tất cả dịch vụ ổn định"
                        : "All systems operational"
                      : isVi
                        ? "Một số dịch vụ đang có độ trễ"
                        : "Partial degradation"
                }
              />
              <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
                {isInitialLoading
                  ? isVi
                    ? "Đang kiểm tra kết nối hệ thống đăng nhập..."
                    : "Checking sign-in availability..."
                  : isOperational
                    ? isVi
                      ? "Đăng nhập hoạt động bình thường"
                      : "Sign-in is operating normally"
                    : isVi
                      ? "Một số thành phần đang cần xử lý"
                      : "Some components need attention"}
              </h1>
              <p className="m-0 text-xs sm:text-sm text-[var(--text-secondary)] tabular-nums">
                {isVi
                  ? `Kiểm tra trực tiếp lúc ${checkedAtLabel} (UTC+7).`
                  : `Live probe checked at ${checkedAtLabel} (UTC+7).`}
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2 shrink-0">
              <button
                type="button"
                onClick={onBackToPortal}
                className="wm-btn-primary h-9 px-3.5 text-xs"
              >
                {isVi ? "Đăng nhập lại" : "Sign in"}
              </button>
              <button
                type="button"
                onClick={() => void load()}
                disabled={loading}
                className="wm-btn-secondary h-9 px-3.5 text-xs"
              >
                <RefreshArrowsIcon className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
                <span>{isVi ? "Kiểm tra lại" : "Re-check"}</span>
              </button>
            </div>
          </div>

          {data && (
            <details className="qts-details mt-5">
              <summary>{isVi ? "Chi tiết kỹ thuật & cam kết dịch vụ" : "Technical details & SLA"}</summary>
              <div className="grid grid-cols-2 gap-4 sm:grid-cols-4 text-xs">
                <div>
                  <div className="text-[var(--text-muted)]">
                    {isVi ? "Mục tiêu sẵn sàng (SLA)" : "Target SLA (not measured uptime)"}
                  </div>
                  <div className="mt-1 font-semibold text-[var(--text-primary)] tabular-nums">
                    {data.uptimeTarget}
                  </div>
                </div>
                <div>
                  <div className="text-[var(--text-muted)]">
                    {isVi ? "Phiên bản nền tảng" : "Platform release"}
                  </div>
                  <div className="mt-1 font-semibold text-[var(--text-primary)]">
                    {data.platformVersion}
                  </div>
                </div>
                <div>
                  <div className="text-[var(--text-muted)]">
                    {isVi ? "Đơn vị đang hoạt động" : "Active units"}
                  </div>
                  <div className="mt-1 font-semibold text-[var(--text-primary)] tabular-nums">
                    {data.activeTenants}
                  </div>
                </div>
                <div>
                  <div className="text-[var(--text-muted)]">
                    {isVi ? "Ứng dụng đang kết nối" : "Connected apps"}
                  </div>
                  <div className="mt-1 font-semibold text-[var(--text-primary)] tabular-nums">
                    {data.activeApps}
                  </div>
                </div>
              </div>
            </details>
          )}
        </section>

        {/* Live Service Probes grouped by user impact */}
        <section className="space-y-4">
          <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
            {isVi ? "Trạng thái theo chức năng sử dụng" : "Service status by user impact"}
          </h2>
          <div className="space-y-3">
            {groupedServices.map((group) => (
              <div key={group.id} className="wm-card overflow-hidden">
                <div className="border-b border-[var(--border-subtle)] bg-[var(--surface-inset)] px-4 py-2 text-xs font-semibold text-[var(--text-secondary)] sm:px-5">
                  {group.title}
                </div>
                <div className="divide-y divide-[var(--border-subtle)]">
                  {group.items.map((svc) => {
                    const ok = svc.status === "OPERATIONAL";
                    return (
                      <div
                        key={svc.code}
                        data-testid={`trust-service-${svc.code}`}
                        className="flex flex-wrap items-center justify-between gap-3 px-4 py-3.5 sm:px-5"
                      >
                        <div className="min-w-0">
                          <div className="text-sm font-medium text-[var(--text-primary)]">
                            {svc.name}
                          </div>
                          <div className="mt-0.5 text-xs text-[var(--text-secondary)]">
                            {svc.detail}
                          </div>
                        </div>
                        <div className="flex items-center gap-3">
                          <span className="font-mono text-xs text-[var(--text-muted)] tabular-nums">
                            {svc.latencyMs}ms
                          </span>
                          <StatusBadge
                            tone={ok ? "green" : "amber"}
                            dot
                            label={
                              ok
                                ? isVi
                                  ? "Hoạt động tốt"
                                  : "Operational"
                                : isVi
                                  ? "Cần chú ý"
                                  : svc.status
                            }
                          />
                        </div>
                      </div>
                    );
                  })}
                </div>
              </div>
            ))}
          </div>
        </section>

        {/* Verified Security Controls */}
        <section className="space-y-3">
          <div className="flex items-center gap-2">
            <ShieldMarkIcon className="h-4 w-4 text-[var(--accent-primary)]" />
            <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
              {isVi ? "Cơ chế bảo vệ đang áp dụng" : "Active Security Controls"}
            </h2>
          </div>
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {(data?.controls ?? []).map((ctrl) => (
              <article key={ctrl.code} className="wm-card p-4 space-y-2">
                <div className="flex items-start justify-between gap-2">
                  <h3 className="m-0 text-sm font-semibold text-[var(--text-primary)]">
                    {ctrl.title}
                  </h3>
                  <StatusBadge
                    tone="green"
                    label={isVi ? "Đang bật" : "Active"}
                    className="shrink-0 text-[11px]"
                  />
                </div>
                <p className="m-0 text-xs leading-relaxed text-[var(--text-secondary)]">
                  {ctrl.description}
                </p>
                {ctrl.specUrl && (
                  <a
                    href={ctrl.specUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="inline-block text-xs font-medium text-[var(--accent-primary)] hover:underline"
                  >
                    {isVi ? "Xem tài liệu tiêu chuẩn ↗" : "View specification ↗"}
                  </a>
                )}
              </article>
            ))}
          </div>
        </section>

        {/* Legal & Compliance footer */}
        <footer className="wm-card flex flex-wrap items-center justify-between gap-3 p-4 sm:px-5 text-xs text-[var(--text-secondary)]">
          <span>
            {isVi
              ? "Tài liệu pháp lý & tuân thủ bảo vệ dữ liệu cá nhân (Nghị định 13/2023/NĐ-CP)"
              : "Legal terms & personal data protection compliance (Decree 13/2023/ND-CP)"}
          </span>
          <div className="flex flex-wrap items-center gap-3">
            <a
              href="/legal/terms"
              data-testid="trust-legal-terms-link"
              onClick={(e) => {
                if (onOpenLegal) {
                  e.preventDefault();
                  onOpenLegal("terms");
                }
              }}
              className="font-medium text-[var(--accent-primary)] no-underline hover:underline"
            >
              {isVi ? "Điều khoản sử dụng" : "Terms of Service"}
            </a>
            <span aria-hidden="true">·</span>
            <a
              href="/legal/privacy"
              data-testid="trust-legal-privacy-link"
              onClick={(e) => {
                if (onOpenLegal) {
                  e.preventDefault();
                  onOpenLegal("privacy");
                }
              }}
              className="font-medium text-[var(--accent-primary)] no-underline hover:underline"
            >
              {isVi ? "Bảo vệ dữ liệu cá nhân (NĐ 13)" : "Privacy Policy (Decree 13)"}
            </a>
          </div>
        </footer>
      </main>
    </div>
  );
}
