import { type FormEvent, useState } from "react";
import { FlaskConical, Send } from "lucide-react";
import { apiClient } from "../api/client";
import type { HrmEventType, HrmSyncResult } from "../api/types";
import { messages, type Locale } from "../i18n/messages";

interface HrmSimulatorPageProps {
  locale: Locale;
}

const HRM_EVENT_TYPES: HrmEventType[] = [
  "USER_CREATED",
  "USER_UPDATED",
  "USER_DISABLED",
  "USER_ENABLED",
  "USER_DELETED"
];

export function HrmSimulatorPage({ locale }: HrmSimulatorPageProps) {
  const m = messages[locale];
  const [tenantSlug, setTenantSlug] = useState("acme-vn");
  const [employeeCode, setEmployeeCode] = useState("NV1001");
  const [eventType, setEventType] = useState<HrmEventType>("USER_CREATED");
  const [sourceVersion, setSourceVersion] = useState("1");
  const [email, setEmail] = useState("nv1001@acme.vn");
  const [firstName, setFirstName] = useState("An");
  const [lastName, setLastName] = useState("Nguyen");
  const [idempotencyKey, setIdempotencyKey] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<HrmSyncResult | null>(null);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    setResult(null);
    try {
      const res = await apiClient.simulateHrmEvent(
        {
          tenantSlug: tenantSlug.trim(),
          employeeCode: employeeCode.trim(),
          eventType,
          sourceVersion: Number(sourceVersion),
          email: email.trim() || undefined,
          firstName: firstName.trim() || undefined,
          lastName: lastName.trim() || undefined
        },
        idempotencyKey.trim() || undefined
      );
      setResult(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to simulate HRM event");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-semibold text-slate-900">{m.hrmSimulator.title}</h2>
        <p className="text-sm text-slate-600">{m.hrmSimulator.subtitle}</p>
      </div>

      <div className="flex items-start gap-2.5 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3 text-xs text-amber-900">
        <FlaskConical className="mt-0.5 h-4 w-4 shrink-0" />
        <span>{m.hrmSimulator.devWarning}</span>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">
          {error}
        </div>
      )}

      <form
        onSubmit={(e) => void handleSubmit(e)}
        className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
      >
        <div className="grid gap-4 md:grid-cols-2">
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.tenantSlug}</span>
            <input
              required
              value={tenantSlug}
              onChange={(e) => setTenantSlug(e.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.employeeCode}</span>
            <input
              required
              value={employeeCode}
              onChange={(e) => setEmployeeCode(e.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.eventType}</span>
            <select
              value={eventType}
              onChange={(e) => setEventType(e.target.value as HrmEventType)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            >
              {HRM_EVENT_TYPES.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </select>
          </label>
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.sourceVersion}</span>
            <input
              required
              type="number"
              min={1}
              value={sourceVersion}
              onChange={(e) => setSourceVersion(e.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.email}</span>
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.idempotencyKey}</span>
            <input
              value={idempotencyKey}
              onChange={(e) => setIdempotencyKey(e.target.value)}
              placeholder="auto-generated if blank"
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.firstName}</span>
            <input
              value={firstName}
              onChange={(e) => setFirstName(e.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-slate-700">{m.hrmSimulator.lastName}</span>
            <input
              value={lastName}
              onChange={(e) => setLastName(e.target.value)}
              className="mt-1 w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            />
          </label>
        </div>

        <div className="flex justify-end">
          <button
            type="submit"
            data-testid="hrm-simulate-submit"
            disabled={submitting}
            className="inline-flex items-center gap-2 rounded-lg bg-[#0f4c81] px-4 py-2 text-sm font-medium text-white hover:bg-[#0a3860] disabled:opacity-50"
          >
            <Send className="h-4 w-4" />
            {m.hrmSimulator.sendEvent}
          </button>
        </div>
      </form>

      {result && (
        <div className="rounded-xl border border-emerald-200 bg-white p-5 shadow-xs space-y-2">
          <h3 className="text-sm font-semibold text-emerald-900">{m.hrmSimulator.resultTitle}</h3>
          <pre className="overflow-auto rounded-lg bg-slate-900 p-3 font-mono text-xs text-slate-100">
            {JSON.stringify(result, null, 2)}
          </pre>
        </div>
      )}
    </div>
  );
}
