import { type FormEvent, useState } from "react";
import { apiClient } from "../api/client";
import type { HrmEventType, HrmSyncResult } from "../api/types";
import { ArrowRightIcon, SimulatorFlaskIcon } from "../components/Icons";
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
  const [tenantSlug, setTenantSlug] = useState("cty-b");
  const [employeeCode, setEmployeeCode] = useState("NV1001");
  const [eventType, setEventType] = useState<HrmEventType>("USER_CREATED");
  const [sourceVersion, setSourceVersion] = useState("1");
  const [email, setEmail] = useState("nv1001@qtsgroup.vn");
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
    <div className="wm-enter space-y-6">
      <div className="border-b border-[#EAEAEA] pb-5">
        <h1 className="font-editorial m-0 text-3xl font-semibold text-[#111111]">
          {m.hrmSimulator.title}
        </h1>
        <p className="mt-1.5 text-sm text-[#5F5E5B]">{m.hrmSimulator.subtitle}</p>
      </div>

      <div className="flex items-start gap-2.5 rounded-md border border-[#EFE0B2] bg-[#FBF3DB]/70 px-4 py-3 text-xs leading-relaxed text-[#7A5100]">
        <SimulatorFlaskIcon className="mt-0.5 h-4 w-4 shrink-0 text-[#7A5100]" />
        <span>{m.hrmSimulator.devWarning}</span>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
        >
          {error}
        </div>
      )}

      <form onSubmit={(e) => void handleSubmit(e)} className="wm-card p-6 space-y-5">
        <div className="grid gap-4 md:grid-cols-2">
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.tenantSlug}</span>
            <input
              required
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              value={tenantSlug}
              onChange={(e) => setTenantSlug(e.target.value)}
              className="wm-input mt-1.5 font-mono"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.employeeCode}</span>
            <input
              required
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              value={employeeCode}
              onChange={(e) => setEmployeeCode(e.target.value)}
              className="wm-input mt-1.5 font-mono"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.eventType}</span>
            <select
              value={eventType}
              onChange={(e) => setEventType(e.target.value as HrmEventType)}
              className="wm-input mt-1.5 font-mono"
            >
              {HRM_EVENT_TYPES.map((type) => (
                <option key={type} value={type}>
                  {type}
                </option>
              ))}
            </select>
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.sourceVersion}</span>
            <input
              required
              type="number"
              min={1}
              value={sourceVersion}
              onChange={(e) => setSourceVersion(e.target.value)}
              className="wm-input mt-1.5 tabular-nums"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.email}</span>
            <input
              type="email"
              autoComplete="email"
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="wm-input mt-1.5"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.idempotencyKey}</span>
            <input
              autoCorrect="off"
              autoCapitalize="none"
              spellCheck={false}
              value={idempotencyKey}
              onChange={(e) => setIdempotencyKey(e.target.value)}
              placeholder="auto-generated if blank"
              className="wm-input mt-1.5 font-mono"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.firstName}</span>
            <input
              value={firstName}
              onChange={(e) => setFirstName(e.target.value)}
              className="wm-input mt-1.5"
            />
          </label>
          <label className="block text-sm">
            <span className="font-medium text-[#111111]">{m.hrmSimulator.lastName}</span>
            <input
              value={lastName}
              onChange={(e) => setLastName(e.target.value)}
              className="wm-input mt-1.5"
            />
          </label>
        </div>

        <div className="flex justify-end border-t border-[#EAEAEA] pt-4">
          <button
            type="submit"
            data-testid="hrm-simulate-submit"
            disabled={submitting}
            className="wm-btn-primary"
          >
            {m.hrmSimulator.sendEvent}
            <ArrowRightIcon className="h-4 w-4" />
          </button>
        </div>
      </form>

      {result && (
        <section className="wm-card border-[#D2E3CF] p-6 space-y-3" role="status">
          <h2 className="m-0 text-sm font-semibold text-[#27512B]">
            {m.hrmSimulator.resultTitle}
          </h2>
          <pre className="m-0 overflow-auto rounded-md border border-[#EAEAEA] bg-[#F7F6F3] p-3.5 font-mono text-xs text-[#2F3437]">
            {JSON.stringify(result, null, 2)}
          </pre>
        </section>
      )}
    </div>
  );
}
