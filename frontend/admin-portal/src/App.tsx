import { useEffect, useState } from "react";
import {
  AppWindow,
  Building2,
  FlaskConical,
  Globe,
  LayoutDashboard,
  ScrollText,
  ShieldAlert,
  ShieldCheck,
  Users
} from "lucide-react";
import { apiClient } from "./api/client";
import type { AdminMeResponse } from "./api/types";
import { messages, type Locale } from "./i18n/messages";
import { ApprovalsPage } from "./pages/ApprovalsPage";
import { AppsPage } from "./pages/AppsPage";
import { AuditDlqPage } from "./pages/AuditDlqPage";
import { DashboardPage } from "./pages/DashboardPage";
import { HrmSimulatorPage } from "./pages/HrmSimulatorPage";
import { TenantsPage } from "./pages/TenantsPage";
import { UsersPage } from "./pages/UsersPage";

type NavKey =
  | "dashboard"
  | "tenants"
  | "apps"
  | "users"
  | "approvals"
  | "audit"
  | "hrm-simulator";

export function App() {
  const [locale, setLocale] = useState<Locale>("vi");
  const [activeNav, setActiveNav] = useState<NavKey>("dashboard");
  const [currentUser, setCurrentUser] = useState<AdminMeResponse | null>(null);
  const [sessionError, setSessionError] = useState<string | null>(null);
  const [stepUpMaxAge, setStepUpMaxAge] = useState<number | null>(null);

  const m = messages[locale];

  useEffect(() => {
    const unsubscribe = apiClient.onStepUpRequired((maxAge) => {
      setStepUpMaxAge(maxAge);
    });
    return unsubscribe;
  }, []);

  useEffect(() => {
    let active = true;
    apiClient
      .getMe()
      .then((me) => {
        if (active) {
          setCurrentUser(me);
          setSessionError(null);
        }
      })
      .catch((err) => {
        if (active) {
          setSessionError(err instanceof Error ? err.message : "SESSION_ERROR");
        }
      });
    return () => {
      active = false;
    };
  }, []);

  function handleStepUpReauth() {
    if (typeof window !== "undefined") {
      const target = `/oauth2/authorization/keycloak?acr_values=urn:company:loa:mfa&max_age=${stepUpMaxAge ?? 900}`;
      window.location.assign(target);
    }
  }

  const navItems: Array<{ key: NavKey; label: string; icon: typeof LayoutDashboard }> = [
    { key: "dashboard", label: m.nav.dashboard, icon: LayoutDashboard },
    { key: "tenants", label: m.nav.tenants, icon: Building2 },
    { key: "apps", label: m.nav.apps, icon: AppWindow },
    { key: "users", label: m.nav.users, icon: Users },
    { key: "approvals", label: m.nav.approvals, icon: ShieldCheck },
    { key: "audit", label: m.nav.auditDlq, icon: ScrollText },
    { key: "hrm-simulator", label: m.nav.hrmSimulator, icon: FlaskConical }
  ];

  return (
    <div className="min-h-screen bg-[#f4f7fb] text-slate-900 flex flex-col">
      {/* Top Enterprise Header */}
      <header className="sticky top-0 z-30 border-b border-[#0a3860] bg-[#0f4c81] text-white shadow-xs">
        <div className="mx-auto flex max-w-[1440px] items-center justify-between gap-4 px-4 py-3 sm:px-6">
          <div className="flex items-center gap-3">
            <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-white/15 font-bold tracking-tight">
              SSO
            </div>
            <div>
              <div className="text-sm font-semibold leading-tight">{m.app.brandTitle}</div>
              <div className="text-xs text-sky-100/90">{m.app.brandSubtitle}</div>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            {currentUser && (
              <div
                data-testid="session-badge"
                className="flex items-center gap-2 rounded-lg bg-white/10 px-3 py-1.5 text-xs"
              >
                <span className="rounded bg-white/20 px-1.5 py-0.5 font-mono font-semibold">
                  {currentUser.role}
                </span>
                <span className="text-sky-100">
                  {currentUser.global
                    ? m.app.globalScope
                    : `${m.app.tenantScope}: ${currentUser.tenantId ?? "—"}`}
                </span>
                <span className="hidden text-sky-200 sm:inline">
                  ({currentUser.email ?? currentUser.subject})
                </span>
              </div>
            )}

            <button
              type="button"
              data-testid="locale-switcher"
              onClick={() => setLocale((prev) => (prev === "vi" ? "en" : "vi"))}
              className="inline-flex items-center gap-1.5 rounded-lg border border-white/25 bg-white/10 px-3 py-1.5 text-xs font-semibold text-white hover:bg-white/20"
            >
              <Globe className="h-3.5 w-3.5" />
              {m.app.switchLang}
            </button>
          </div>
        </div>
      </header>

      {/* Step-Up MFA Re-Authentication Banner */}
      {stepUpMaxAge !== null && (
        <div
          role="alert"
          data-testid="step-up-banner"
          className="border-b border-amber-300 bg-amber-50 px-4 py-3 text-amber-950"
        >
          <div className="mx-auto flex max-w-[1440px] flex-wrap items-center justify-between gap-3">
            <div className="flex items-start gap-2.5">
              <ShieldAlert className="mt-0.5 h-5 w-5 shrink-0 text-amber-700" />
              <div>
                <div className="text-sm font-semibold">{m.app.stepUpTitle}</div>
                <p className="text-xs text-amber-900">
                  {m.app.stepUpDescription(stepUpMaxAge)}
                </p>
              </div>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={handleStepUpReauth}
                className="rounded-lg bg-[#0f4c81] px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-[#0a3860]"
              >
                {m.app.stepUpReauthButton}
              </button>
              <button
                type="button"
                onClick={() => setStepUpMaxAge(null)}
                className="rounded-lg border border-amber-300 bg-white px-3 py-1.5 text-xs font-medium text-amber-900 hover:bg-amber-100"
              >
                {m.app.dismiss}
              </button>
            </div>
          </div>
        </div>
      )}

      {sessionError && (
        <div className="border-b border-rose-200 bg-rose-50 px-4 py-2 text-xs text-rose-800">
          <div className="mx-auto max-w-[1440px]">
            {sessionError === "SESSION_ERROR" ? m.app.sessionError : sessionError}
          </div>
        </div>
      )}

      {/* Main Layout */}
      <div className="mx-auto flex w-full max-w-[1440px] flex-1 flex-col gap-6 px-4 py-6 sm:px-6 lg:flex-row">
        <aside className="w-full shrink-0 lg:w-64">
          <nav className="rounded-xl border border-slate-200 bg-white p-2 shadow-xs space-y-1">
            {navItems.map(({ key, label, icon: Icon }) => {
              const isActive = activeNav === key;
              return (
                <button
                  key={key}
                  type="button"
                  data-testid={`nav-${key}`}
                  onClick={() => setActiveNav(key)}
                  className={`flex w-full items-center gap-2.5 rounded-lg px-3 py-2.5 text-left text-sm font-medium transition-colors ${
                    isActive
                      ? "bg-[#0f4c81] text-white"
                      : "text-slate-700 hover:bg-[#e6eff8] hover:text-[#0f4c81]"
                  }`}
                >
                  <Icon className="h-4 w-4 shrink-0" />
                  <span>{label}</span>
                </button>
              );
            })}
          </nav>
        </aside>

        <main className="min-w-0 flex-1">
          {activeNav === "dashboard" && <DashboardPage locale={locale} />}
          {activeNav === "tenants" && <TenantsPage locale={locale} />}
          {activeNav === "apps" && <AppsPage locale={locale} currentUser={currentUser} />}
          {activeNav === "users" && <UsersPage locale={locale} currentUser={currentUser} />}
          {activeNav === "approvals" && (
            <ApprovalsPage locale={locale} currentUser={currentUser} />
          )}
          {activeNav === "audit" && <AuditDlqPage locale={locale} />}
          {activeNav === "hrm-simulator" && <HrmSimulatorPage locale={locale} />}
        </main>
      </div>
    </div>
  );
}
