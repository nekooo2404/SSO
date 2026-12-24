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
        <h2 className="text-xl font-semibold tracking-tight text-[#eef2f8]">
          {m.hrmSimulator.title}
        </h2>
        <p className="mt-0.5 text-sm text-[#9fb0c9]">{m.hrmSimulator.subtitle}</p>
      </div>

      <div className="flex items-start gap-2.5 rounded-lg border border-amber-500/35 bg-amber-500/12 px-4 py-3 text-xs leading-relaxed text-amber-200">
        <FlaskConical className="mt-0.5 h-4 w-4 shrink-0 text-amber-400" />
        <span>{m.hrmSimulator.devWarning}</span>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-lg border border-rose-500/35 bg-rose-500/12 px-4 py-3 text-sm text-rose-200"
        >
          {error}
        </div>
      )}

      <form
        onSubmit={(e) => void handleSubmit(e)}
        className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5 space-y-4"
      >
        <div className="grid gap-4 md:grid-cols-2">
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.tenantSlug}</span>
            <input
              required
              value={tenantSlug}
              onChange={(e) => setTenantSlug(e.target.value)}
              className="obs-input mt-1.5 font-mono"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.employeeCode}</span>
            <input
              required
              value={employeeCode}
              onChange={(e) => setEmployeeCode(e.target.value)}
              className="obs-input mt-1.5 font-mono"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.eventType}</span>
            <select
              value={eventType}
              onChange={(e) => setEventType(e.target.value as HrmEventType)}
              className="obs-input mt-1.5 font-mono"
            >
              {HRM_EVENT_TYPES.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </select>
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.sourceVersion}</span>
            <input
              required
              type="number"
              min={1}
              value={sourceVersion}
              onChange={(e) => setSourceVersion(e.target.value)}
              className="obs-input mt-1.5 tabular-nums"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.email}</span>
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="obs-input mt-1.5"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.idempotencyKey}</span>
            <input
              value={idempotencyKey}
              onChange={(e) => setIdempotencyKey(e.target.value)}
              placeholder="auto-generated if blank"
              className="obs-input mt-1.5 font-mono"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.firstName}</span>
            <input
              value={firstName}
              onChange={(e) => setFirstName(e.target.value)}
              className="obs-input mt-1.5"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#dbe4f3]">{m.hrmSimulator.lastName}</span>
            <input
              value={lastName}
              onChange={(e) => setLastName(e.target.value)}
              className="obs-input mt-1.5"
            />
          </label>
        </div>

        <div className="flex justify-end border-t border-[#1e2b42] pt-4">
          <button
            type="submit"
            data-testid="hrm-simulate-submit"
            disabled={submitting}
            className="obs-btn-primary"
          >
            <Send className="h-4 w-4" />
            {m.hrmSimulator.sendEvent}
          </button>
        </div>
      </form>

      {result && (
        <div className="rounded-xl border border-emerald-500/35 bg-[#131b2b] p-5 space-y-2.5">
          <h3 className="text-sm font-semibold text-emerald-300">{m.hrmSimulator.resultTitle}</h3>
          <pre className="overflow-auto rounded-lg border border-[#1e2b42] bg-[#0b101b] p-3 font-mono text-xs text-[#dbe4f3] m-0">
            {JSON.stringify(result, null, 2)}
          </pre>
        </div>
      )}
    </div>
  );
}
