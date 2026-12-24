import { useCallback, useEffect, useState } from "react";
import { apiClient } from "../api/client";
import type { AdminMeResponse, ApprovalRequestResponse } from "../api/types";
import {
  AlertMarkIcon,
  CheckMarkIcon,
  CloseMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { statusPillClass } from "../components/statusStyles";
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
        setFeedback(`${m.approvals.approvedSuccess}: ${req.operationId}`);
      } else {
        await apiClient.rejectRequest(req.id, body);
        setFeedback(`${m.approvals.rejectedSuccess}: ${req.operationId}`);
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
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-[#EAEAEA] pb-5">
        <div>
          <h1 className="font-editorial m-0 text-3xl font-semibold text-[#111111]">
            {m.approvals.title}
          </h1>
          <p className="mt-1.5 text-sm text-[#5F5E5B]">{m.approvals.subtitle}</p>
        </div>
        <button type="button" onClick={() => void load()} className="wm-btn-secondary">
          <RefreshArrowsIcon className={`h-4 w-4 text-[#5F5E5B] ${loading ? "animate-spin" : ""}`} />
          {m.common.refresh}
        </button>
      </div>

      <div
        role="tablist"
        aria-label={m.approvals.title}
        className="inline-flex items-center gap-1 rounded-md border border-[#EAEAEA] bg-[#FFFFFF] p-1"
      >
        <button
          type="button"
          role="tab"
          aria-selected={tab === "pending"}
          onClick={() => setTab("pending")}
          className={`rounded px-3.5 py-1.5 text-sm font-medium transition-colors tabular-nums cursor-pointer ${
            tab === "pending"
              ? "bg-[#111111] text-[#FFFFFF]"
              : "text-[#5F5E5B] hover:bg-[#F2F1ED] hover:text-[#111111]"
          }`}
        >
          {m.approvals.pendingTab} ({pendingList.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === "decided"}
          onClick={() => setTab("decided")}
          className={`rounded px-3.5 py-1.5 text-sm font-medium transition-colors tabular-nums cursor-pointer ${
            tab === "decided"
              ? "bg-[#111111] text-[#FFFFFF]"
              : "text-[#5F5E5B] hover:bg-[#F2F1ED] hover:text-[#111111]"
          }`}
        >
          {m.approvals.decidedTab} ({decidedList.length})
        </button>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-md border border-[#F5CFD1] bg-[#FDEBEC] px-4 py-3 text-sm text-[#8F2624]"
        >
          {error}
        </div>
      )}
      {feedback && (
        <div
          role="status"
          className="rounded-md border border-[#D2E3CF] bg-[#EDF3EC] px-4 py-3 text-sm text-[#27512B]"
        >
          {feedback}
        </div>
      )}

      {visibleList.length === 0 ? (
        <div className="wm-card p-10 text-center text-sm text-[#5F5E5B]">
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
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="wm-pill border border-[#C2E2F7] bg-[#E1F3FE] text-[#185882] font-mono">
                        {req.actionType}
                      </span>
                      <span className={`wm-pill ${statusPillClass(req.status)}`}>
                        {req.status}
                      </span>
                      <span className="font-mono text-xs text-[#5F5E5B] tabular-nums">
                        {m.approvals.operationId}: {req.operationId} · v{req.version}
                      </span>
                    </div>
                    <div className="mt-2.5 text-xs text-[#5F5E5B]">
                      <span>
                        {m.approvals.requester}:{" "}
                        <strong className="font-mono text-[#111111]">{req.requesterSub}</strong>
                      </span>
                      {req.approverSub && (
                        <span className="ml-4">
                          {m.approvals.approver}:{" "}
                          <strong className="font-mono text-[#111111]">{req.approverSub}</strong>
                        </span>
                      )}
                    </div>
                  </div>
                </div>

                <div>
                  <div className="mb-1.5 text-xs font-medium text-[#5F5E5B]">
                    {m.approvals.payloadPreview}
                  </div>
                  <pre className="m-0 max-h-48 overflow-auto rounded-md border border-[#EAEAEA] bg-[#F7F6F3] p-3.5 font-mono text-xs text-[#2F3437]">
                    {formatJson(req.payloadJson)}
                  </pre>
                </div>

                {req.decisionReason && (
                  <div className="rounded-md border border-[#EAEAEA] bg-[#FBFBFA] px-3.5 py-2 text-xs text-[#2F3437]">
                    {req.decisionReason}
                  </div>
                )}

                {isPending && (
                  <div className="space-y-3 border-t border-[#EAEAEA] pt-4">
                    {isSelfRequest && (
                      <div className="flex items-center gap-2 rounded-md border border-[#EFE0B2] bg-[#FBF3DB] px-3.5 py-2 text-xs text-[#7A5100]">
                        <AlertMarkIcon className="h-4 w-4 shrink-0 text-[#7A5100]" />
                        <span>{m.approvals.sodDisabledHint}</span>
                      </div>
                    )}
                    <div className="flex flex-wrap items-end gap-2.5">
                      <div className="min-w-60 flex-1">
                        <label
                          htmlFor={reasonInputId}
                          className="mb-1 block text-xs font-medium text-[#5F5E5B]"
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
