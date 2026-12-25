import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { AdminMeResponse, ApprovalRequestResponse } from "../api/types";
import {
  AlertMarkIcon,
  CheckMarkIcon,
  CloseMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import {
  actionTypeLabel,
  statusDotClass,
  statusLabel,
  statusPillClass
} from "../components/statusStyles";
import { messages, type Locale } from "../i18n/messages";

interface ApprovalsPageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

function formatJson(raw: string): string {
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
}

export function ApprovalsPage({ locale, currentUser }: ApprovalsPageProps) {
  const m = messages[locale];
  const [requests, setRequests] = useState<ApprovalRequestResponse[]>([]);
  const [tab, setTab] = useState<"pending" | "decided">("pending");
  const [reasons, setReasons] = useState<Record<string, string>>({});
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [feedback, setFeedback] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await apiClient.listApprovals();
      setRequests(list);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load approval requests");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function handleDecision(req: ApprovalRequestResponse, decision: "approve" | "reject") {
    setBusyId(req.id);
    setError(null);
    setFeedback(null);
    try {
      const body = {
        expectedVersion: req.version,
        reason: reasons[req.id]?.trim() || undefined
      };
      if (decision === "approve") {
        await apiClient.approveRequest(req.id, body);
        setFeedback(`${m.approvals.approvedSuccess}: ${actionTypeLabel(req.actionType, locale)}`);
      } else {
        await apiClient.rejectRequest(req.id, body);
        setFeedback(`${m.approvals.rejectedSuccess}: ${actionTypeLabel(req.actionType, locale)}`);
      }
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Decision failed");
    } finally {
      setBusyId(null);
    }
  }

  const pendingList = requests.filter((r) => r.status === "PENDING");
  const decidedList = requests.filter((r) => r.status !== "PENDING");
  const visibleList = tab === "pending" ? pendingList : decidedList;

  return (
    <div className="wm-enter space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[var(--border-subtle)] pb-5">
        <div>
          <h1 className="font-editorial m-0 text-2xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {m.approvals.title}
          </h1>
          <p className="mt-1.5 mb-0 text-sm text-[var(--text-secondary)]">
            {m.approvals.subtitle}
          </p>
        </div>
        <button type="button" onClick={() => void load()} className="wm-btn-secondary">
          <RefreshArrowsIcon
            className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
          />
          {m.common.refresh}
        </button>
      </div>

      <div
        role="tablist"
        aria-label={m.approvals.title}
        className="inline-flex items-center gap-1 rounded-lg border border-[var(--border-subtle)] bg-[var(--surface-card)] p-1"
      >
        <button
          type="button"
          role="tab"
          aria-selected={tab === "pending"}
          onClick={() => setTab("pending")}
          className={`rounded-md px-3.5 py-1.5 text-sm font-medium transition-colors tabular-nums cursor-pointer ${
            tab === "pending"
              ? "bg-[var(--accent-primary)] text-white"
              : "text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          }`}
        >
          {m.approvals.pendingTab} ({pendingList.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === "decided"}
          onClick={() => setTab("decided")}
          className={`rounded-md px-3.5 py-1.5 text-sm font-medium transition-colors tabular-nums cursor-pointer ${
            tab === "decided"
              ? "bg-[var(--accent-primary)] text-white"
              : "text-[var(--text-secondary)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)]"
          }`}
        >
          {m.approvals.decidedTab} ({decidedList.length})
        </button>
      </div>

      {error && (
        <div role="alert" className="wm-alert-error px-4 py-3 text-sm">
          {error}
        </div>
      )}
      {feedback && (
        <div role="status" className="wm-alert-success px-4 py-3 text-sm">
          {feedback}
        </div>
      )}

      {visibleList.length === 0 ? (
        <div className="wm-card p-10 text-center text-sm text-[var(--text-secondary)]">
          {loading ? m.common.loading : m.common.noData}
        </div>
      ) : (
        <div className="space-y-4">
          {visibleList.map((req) => {
            const isSelfRequest =
              currentUser !== null &&
              req.requesterSub === currentUser.subject &&
              (!req.requesterIss || req.requesterIss === currentUser.issuer);
            const isPending = req.status === "PENDING";
            const reasonInputId = `approval-reason-${req.id}`;

            return (
              <article
                key={req.id}
                data-testid={`approval-card-${req.operationId}`}
                className="wm-card p-6 space-y-4"
              >
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <div className="flex flex-wrap items-center gap-2.5">
                      <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                        {actionTypeLabel(req.actionType, locale)}
                      </h2>
                      <span
                        title={req.status}
                        className={`wm-pill ${statusPillClass(req.status)}`}
                      >
                        <span className={`wm-dot ${statusDotClass(req.status)}`} aria-hidden="true" />
                        {statusLabel(req.status, locale)}
                      </span>
                      <span className="font-mono text-xs text-[var(--text-muted)] tabular-nums">
                        {req.operationId}
                      </span>
                    </div>
                    <div className="mt-2 text-xs text-[var(--text-secondary)]">
                      <span>
                        {m.approvals.requester}:{" "}
                        <span className="font-mono text-[var(--text-primary)]">
                          {req.requesterSub}
                        </span>
                      </span>
                      {req.approverSub && (
                        <span className="ml-4">
                          {m.approvals.approver}:{" "}
                          <span className="font-mono text-[var(--text-primary)]">
                            {req.approverSub}
                          </span>
                        </span>
                      )}
                    </div>
                  </div>
                </div>

                <details className="qts-details">
                  <summary>{m.approvals.payloadPreview}</summary>
                  <pre className="m-0 max-h-48 overflow-auto font-mono text-xs text-[var(--text-body)]">
                    {formatJson(req.payloadJson)}
                  </pre>
                </details>

                {req.decisionReason && (
                  <div className="qts-inset rounded-lg px-3.5 py-2 text-xs text-[var(--text-body)]">
                    {req.decisionReason}
                  </div>
                )}

                {isPending && (
                  <div className="space-y-3 border-t border-[var(--border-subtle)] pt-4">
                    {isSelfRequest && (
                      <div className="wm-alert-warning flex items-center gap-2 px-3.5 py-2 text-xs">
                        <AlertMarkIcon className="h-4 w-4 shrink-0" />
                        <span>{m.approvals.sodDisabledHint}</span>
                      </div>
                    )}
                    <div className="flex flex-wrap items-end gap-2.5">
                      <div className="min-w-60 flex-1">
                        <label
                          htmlFor={reasonInputId}
                          className="mb-1 block text-xs font-medium text-[var(--text-secondary)]"
                        >
                          {m.approvals.reasonLabel}
                        </label>
                        <input
                          id={reasonInputId}
                          name="reason"
                          type="text"
                          value={reasons[req.id] ?? ""}
                          onChange={(e) =>
                            setReasons((prev) => ({ ...prev, [req.id]: e.target.value }))
                          }
                          placeholder={m.approvals.reasonPlaceholder}
                          className="wm-input py-1.5"
                        />
                      </div>
                      <button
                        type="button"
                        data-testid={`approve-btn-${req.operationId}`}
                        disabled={currentUser === null || isSelfRequest || busyId === req.id}
                        title={isSelfRequest ? m.approvals.sodDisabledHint : undefined}
                        onClick={() => void handleDecision(req, "approve")}
                        className="wm-btn-primary py-2"
                      >
                        <CheckMarkIcon className="h-4 w-4" />
                        {m.approvals.approveButton}
                      </button>
                      <button
                        type="button"
                        data-testid={`reject-btn-${req.operationId}`}
                        disabled={busyId === req.id}
                        onClick={() => void handleDecision(req, "reject")}
                        className="wm-btn-danger py-2 px-3.5 text-sm"
                      >
                        <CloseMarkIcon className="h-4 w-4" />
                        {m.approvals.rejectButton}
                      </button>
                    </div>
                  </div>
                )}
              </article>
            );
          })}
        </div>
      )}
    </div>
  );
}
