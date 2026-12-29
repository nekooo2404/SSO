import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { TrustStatusResponse } from "../api/types";
import {
  MoonIcon,
  RefreshArrowsIcon,
  ShieldMarkIcon,
  SunIcon
} from "../components/Icons";
import { QtsBrandMark } from "../components/QtsBrandMark";
import type { Locale } from "../i18n/messages";

interface TrustStatusPageProps {
  locale: Locale;
  theme: "light" | "dark";
  onToggleTheme: () => void;
  onToggleLocale: () => void;
  onBackToPortal: () => void;
}

export function TrustStatusPage({
  locale,
  theme,
  onToggleTheme,
  onToggleLocale,
  onBackToPortal
}: TrustStatusPageProps) {
  const isVi = locale === "vi";
  const [data, setData] = useState<TrustStatusResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await apiClient.getPublicTrustStatus();
      setData(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load status");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const isInitialLoading = loading && !data;
  const isOperational = data?.overallStatus === "OPERATIONAL";
  const checkedAtLabel = (() => {
    if (!data?.checkedAt) return "—";
    const d = new Date(data.checkedAt);
    return Number.isNaN(d.getTime()) ? "—" : d.toLocaleString(isVi ? "vi-VN" : "en-US");
  })();

  return (
    <div
      data-testid="public-trust-page"
      className="min-h-[100dvh] bg-[var(--surface-canvas)] text-[var(--text-body)]"
    >
      <header className="sticky top-0 z-20 border-b border-[var(--border-subtle)] bg-[var(--surface-shell)]/90 backdrop-blur-md">
        <div className="mx-auto flex max-w-[1040px] items-center justify-between gap-3 px-4 py-3 sm:px-6">
          <div className="flex min-w-0 items-center gap-2.5">
            <QtsBrandMark size={32} />
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold tracking-tight text-[var(--text-primary)]">
                QTS Identity Trust Center
              </div>
              <div className="truncate text-xs text-[var(--text-secondary)]">
                {isVi ? "Trạng thái thời gian thực & Kiến trúc Bảo mật" : "Live System Status & Security Posture"}
              </div>
            </div>
          </div>
          <div className="flex shrink-0 items-center gap-1.5 sm:gap-2">
            <button
              type="button"
              onClick={onToggleTheme}
              aria-label={theme === "light" ? "Dark theme" : "Light theme"}
              className="wm-btn-secondary h-10 w-10 p-0 sm:h-9 sm:w-9"
            >
              {theme === "light" ? <MoonIcon className="h-4 w-4" /> : <SunIcon className="h-4 w-4" />}
            </button>
            <button
              type="button"
              onClick={onToggleLocale}
              className="wm-btn-secondary h-10 px-2.5 text-xs font-semibold sm:h-9"
            >
              {isVi ? "EN" : "VI"}
            </button>
            <button
              type="button"
              data-testid="trust-back-portal-btn"
              onClick={onBackToPortal}
              className="wm-btn-primary h-10 px-3.5 text-xs sm:h-9"
            >
              {isVi ? "Đăng nhập" : "Sign in"}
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

        {/* Hero live overall status */}
        <section
          className={`wm-card p-5 sm:p-7 border ${
            isInitialLoading
              ? "border-[var(--border-subtle)]"
              : isOperational
                ? "border-[var(--sem-green-border)]"
                : "border-[var(--sem-amber-border)]"
          }`}
        >
          <div className="flex flex-wrap items-start justify-between gap-4">
            <div className="space-y-2">
              <div className="inline-flex items-center gap-2 rounded-full border border-[var(--border-subtle)] bg-[var(--surface-inset)] px-3 py-1 text-xs font-medium">
                <span
                  className={`h-2.5 w-2.5 rounded-full ${
                    isInitialLoading
                      ? "bg-[var(--text-muted)]"
                      : isOperational
                        ? "bg-emerald-500"
                        : "bg-amber-500"
                  }`}
                  aria-hidden="true"
                />
                <span className="text-[var(--text-primary)]">
                  {loading && !data
                    ? isVi
                      ? "Đang kiểm tra trạng thái..."
                      : "Checking live status..."
                    : isOperational
                      ? isVi
                        ? "Tất cả dịch vụ đang hoạt động ổn định"
                        : "All Systems Operational"
                      : isVi
                        ? "Một số dịch vụ đang có độ trễ hoặc chờ xử lý"
                        : "Partial System Degradation"}
                </span>
              </div>
              <h1 className="font-editorial m-0 text-2xl font-semibold text-[var(--text-primary)] sm:text-3xl">
                {isVi
                  ? "Nền tảng Xác thực & Quản trị Doanh nghiệp QTS"
                  : "QTS Enterprise Identity & Governance Platform"}
              </h1>
              <p className="m-0 max-w-2xl text-sm leading-relaxed text-[var(--text-secondary)]">
                {isVi
                  ? "Kiểm chứng minh bạch tình trạng vận hành theo thời gian thực và các lớp bảo mật Zero-Trust đang bảo vệ hệ sinh thái QTS SSO & QSystem."
                  : "Real-time operational transparency and verified Zero-Trust security controls protecting QTS SSO & QSystem."}
              </p>
            </div>
            <button
              type="button"
              onClick={() => void load()}
              disabled={loading}
              className="wm-btn-secondary h-10 px-3.5 text-xs"
            >
              <RefreshArrowsIcon className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
              <span>{isVi ? "Kiểm tra lại" : "Re-check"}</span>
            </button>
          </div>

          {data && (
            <div className="mt-5 grid grid-cols-2 gap-3 border-t border-[var(--border-subtle)] pt-5 sm:grid-cols-4">
              <div>
                <div className="text-xs text-[var(--text-muted)]">
                  {isVi ? "Cam kết SLA" : "Target SLA"}
                </div>
                <div className="mt-1 text-lg font-semibold text-[var(--text-primary)] tabular-nums">
                  {data.uptimeTarget}
                </div>
              </div>
              <div>
                <div className="text-xs text-[var(--text-muted)]">
                  {isVi ? "Phiên bản nền tảng" : "Platform Release"}
                </div>
                <div className="mt-1 text-sm font-semibold text-[var(--text-primary)]">
                  {data.platformVersion}
                </div>
              </div>
              <div>
                <div className="text-xs text-[var(--text-muted)]">
                  {isVi ? "Doanh nghiệp hoạt động" : "Active Enterprises"}
                </div>
                <div className="mt-1 text-lg font-semibold text-[var(--text-primary)] tabular-nums">
                  {data.activeTenants}
                </div>
              </div>
              <div>
                <div className="text-xs text-[var(--text-muted)]">
                  {isVi ? "Kiểm tra lúc" : "Last Checked"}
                </div>
                <div className="mt-1 text-xs font-medium text-[var(--text-secondary)] tabular-nums">
                  {checkedAtLabel}
                </div>
              </div>
            </div>
          )}
        </section>

        {/* Live Service Probes */}
        <section className="space-y-3">
          <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
            {isVi ? "Trạng thái các thành phần lõi" : "Core Infrastructure Components"}
          </h2>
          <div className="wm-card divide-y divide-[var(--border-subtle)]">
            {(data?.services ?? []).map((svc) => {
              const ok = svc.status === "OPERATIONAL";
              return (
                <div
                  key={svc.code}
                  data-testid={`trust-service-${svc.code}`}
                  className="flex flex-wrap items-center justify-between gap-3 px-4 py-3.5 sm:px-5"
                >
                  <div className="min-w-0">
                    <div className="text-sm font-medium text-[var(--text-primary)]">{svc.name}</div>
                    <div className="mt-0.5 text-xs text-[var(--text-secondary)]">{svc.detail}</div>
                  </div>
                  <div className="flex items-center gap-3">
                    <span className="font-mono text-xs text-[var(--text-muted)] tabular-nums">
                      {svc.latencyMs}ms
                    </span>
                    <span className={ok ? "wm-pill wm-pill-green" : "wm-pill wm-pill-amber"}>
                      <span className={ok ? "wm-dot wm-dot-green" : "wm-dot wm-dot-amber"} />
                      {ok
                        ? isVi
                          ? "Hoạt động tốt"
                          : "Operational"
                        : isVi
                          ? "Cần chú ý"
                          : svc.status}
                    </span>
                  </div>
                </div>
              );
            })}
          </div>
        </section>

        {/* Enterprise Security Controls */}
        <section className="space-y-3">
          <div className="flex items-center gap-2">
            <ShieldMarkIcon className="h-4 w-4 text-[var(--accent-primary)]" />
            <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
              {isVi ? "Tiêu chuẩn Bảo mật Đang Áp Dụng" : "Active Enterprise Security Controls"}
            </h2>
          </div>
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {(data?.controls ?? []).map((ctrl) => (
              <article key={ctrl.code} className="wm-card p-4 space-y-2">
                <div className="flex items-center justify-between gap-2">
                  <h3 className="m-0 text-sm font-semibold text-[var(--text-primary)]">{ctrl.title}</h3>
                  <span className="wm-pill wm-pill-green shrink-0 text-[11px]">
                    {isVi ? "Đang bật" : "Active"}
                  </span>
                </div>
                <p className="m-0 text-xs leading-relaxed text-[var(--text-secondary)]">
                  {ctrl.description}
                </p>
              </article>
            ))}
          </div>
        </section>

        <footer className="border-t border-[var(--border-subtle)] pt-5 text-center text-xs text-[var(--text-muted)]">
          © {new Date().getFullYear()} QTS Group · Protected by QTS Identity
        </footer>
      </main>
    </div>
  );
}
