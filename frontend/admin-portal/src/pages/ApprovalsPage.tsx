import { useCallback, useEffect, useState } from "react";
import { CheckCircle2, RefreshCw, ShieldBan, XCircle } from "lucide-react";
import { apiClient } from "../api/client";
import type { AdminMeResponse, ApprovalRequestResponse } from "../api/types";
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
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-[#eef2f8]">
            {m.approvals.title}
          </h2>
          <p className="mt-0.5 text-sm text-[#9fb0c9]">{m.approvals.subtitle}</p>
        </div>
        <button type="button" onClick={() => void load()} className="obs-btn-secondary">
          <RefreshCw className={`h-4 w-4 text-[#9fb0c9] ${loading ? "animate-spin" : ""}`} />
          {m.common.refresh}
        </button>
      </div>

      <div className="inline-flex items-center gap-1 rounded-lg border border-[#1e2b42] bg-[#0e1420] p-1">
        <button
          type="button"
          onClick={() => setTab("pending")}
          className={`rounded-md px-3.5 py-1.5 text-sm font-medium transition-colors tabular-nums cursor-pointer ${
            tab === "pending"
              ? "bg-[#2563eb] text-white"
              : "text-[#9fb0c9] hover:bg-[#192438] hover:text-[#eef2f8]"
          }`}
        >
          {m.approvals.pendingTab} ({pendingList.length})
        </button>
        <button
          type="button"
          onClick={() => setTab("decided")}
          className={`rounded-md px-3.5 py-1.5 text-sm font-medium transition-colors tabular-nums cursor-pointer ${
            tab === "decided"
              ? "bg-[#2563eb] text-white"
              : "text-[#9fb0c9] hover:bg-[#192438] hover:text-[#eef2f8]"
          }`}
        >
          {m.approvals.decidedTab} ({decidedList.length})
        </button>
      </div>

      {error && (
        <div
          role="alert"
          className="rounded-lg border border-rose-500/35 bg-rose-500/12 px-4 py-3 text-sm text-rose-200"
        >
          {error}
        </div>
      )}
      {feedback && (
        <div className="rounded-lg border border-emerald-500/35 bg-emerald-500/12 px-4 py-3 text-sm text-emerald-200">
          {feedback}
        </div>
      )}

      {visibleList.length === 0 ? (
        <div className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-8 text-center text-sm text-[#9fb0c9]">
          {loading ? m.common.loading : m.common.noData}
        </div>
      ) : (
        <div className="space-y-4">
          {visibleList.map((req) => {
            const isSelfRequest =
              currentUser !== null && req.requesterSub === currentUser.subject;
            const isPending = req.status === "PENDING";

            return (
              <div
                key={req.id}
                data-testid={`approval-card-${req.operationId}`}
                className="rounded-xl border border-[#1e2b42] bg-[#131b2b] p-5 space-y-4"
              >
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="rounded-md border border-sky-500/30 bg-sky-500/15 px-2.5 py-0.5 font-mono text-xs font-semibold text-sky-300">
                        {req.actionType}
                      </span>
                      <span
                        className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${statusPillClass(
                          req.status
                        )}`}
                      >
                        {req.status}
                      </span>
                      <span className="font-mono text-xs text-[#9fb0c9] tabular-nums">
                        {m.approvals.operationId}: {req.operationId} · v{req.version}
                      </span>
                    </div>
                    <div className="mt-2 text-xs text-[#9fb0c9]">
                      <span>
                        {m.approvals.requester}:{" "}
                        <strong className="font-mono text-[#eef2f8]">{req.requesterSub}</strong>
                      </span>
                      {req.approverSub && (
                        <span className="ml-4">
                          {m.approvals.approver}:{" "}
                          <strong className="font-mono text-[#eef2f8]">{req.approverSub}</strong>
                        </span>
                      )}
                    </div>
                  </div>
                </div>

                <div>
                  <div className="mb-1.5 text-xs font-medium text-[#9fb0c9]">
                    {m.approvals.payloadPreview}
                  </div>
                  <pre className="max-h-48 overflow-auto rounded-lg border border-[#1e2b42] bg-[#0b101b] p-3 font-mono text-xs text-[#dbe4f3] m-0">
                    {formatJson(req.payloadJson)}
                  </pre>
                </div>

                {req.decisionReason && (
                  <div className="rounded-lg border border-[#1e2b42] bg-[#0b101b] px-3 py-2 text-xs text-[#dbe4f3]">
                    {req.decisionReason}
                  </div>
                )}

                {isPending && (
                  <div className="space-y-3 border-t border-[#1e2b42] pt-4">
                    {isSelfRequest && (
                      <div className="flex items-center gap-2 rounded-lg border border-amber-500/35 bg-amber-500/12 px-3 py-2 text-xs text-amber-200">
                        <ShieldBan className="h-4 w-4 shrink-0 text-amber-400" />
                        <span>{m.approvals.sodDisabledHint}</span>
                      </div>
                    )}
                    <div className="flex flex-wrap items-center gap-2">
                      <input
                        type="text"
                        value={reasons[req.id] ?? ""}
                        onChange={(e) =>
                          setReasons((prev) => ({ ...prev, [req.id]: e.target.value }))
                        }
                        placeholder={m.approvals.reasonPlaceholder}
                        className="obs-input min-w-60 flex-1 py-1.5"
                      />
                      <button
                        type="button"
                        data-testid={`approve-btn-${req.operationId}`}
                        disabled={currentUser === null || isSelfRequest || busyId === req.id}
                        title={isSelfRequest ? m.approvals.sodDisabledHint : undefined}
                        onClick={() => void handleDecision(req, "approve")}
                        className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-600 px-3.5 py-2 text-sm font-medium text-white hover:bg-emerald-500 disabled:cursor-not-allowed disabled:bg-[#1e2b42] disabled:text-[#7f93b0] transition-colors cursor-pointer"
                      >
                        <CheckCircle2 className="h-4 w-4" />
                        {m.approvals.approveButton}
                      </button>
                      <button
                        type="button"
                        data-testid={`reject-btn-${req.operationId}`}
                        disabled={busyId === req.id}
                        onClick={() => void handleDecision(req, "reject")}
                        className="inline-flex items-center gap-1.5 rounded-lg border border-rose-500/35 bg-rose-500/12 px-3.5 py-2 text-sm font-medium text-rose-300 hover:bg-rose-500/20 disabled:opacity-50 transition-colors cursor-pointer"
                      >
                        <XCircle className="h-4 w-4" />
                        {m.approvals.rejectButton}
                      </button>
                    </div>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
