import { useCallback, useEffect, useState } from "react";
import { CheckCircle2, RefreshCw, ShieldBan, XCircle } from "lucide-react";
import { apiClient } from "../api/client";
import type { AdminMeResponse, ApprovalRequestResponse } from "../api/types";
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
          <h2 className="text-xl font-semibold text-slate-900">{m.approvals.title}</h2>
          <p className="text-sm text-slate-600">{m.approvals.subtitle}</p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50"
        >
          <RefreshCw className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
          {m.common.refresh}
        </button>
      </div>

      <div className="flex gap-2 border-b border-slate-200 pb-2">
        <button
          type="button"
          onClick={() => setTab("pending")}
          className={`rounded-lg px-3.5 py-1.5 text-sm font-medium ${
            tab === "pending"
              ? "bg-[#0f4c81] text-white"
              : "bg-white text-slate-700 hover:bg-slate-100"
          }`}
        >
          {m.approvals.pendingTab} ({pendingList.length})
        </button>
        <button
          type="button"
          onClick={() => setTab("decided")}
          className={`rounded-lg px-3.5 py-1.5 text-sm font-medium ${
            tab === "decided"
              ? "bg-[#0f4c81] text-white"
              : "bg-white text-slate-700 hover:bg-slate-100"
          }`}
        >
          {m.approvals.decidedTab} ({decidedList.length})
        </button>
      </div>

      {error && (
        <div className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-sm text-rose-800">
          {error}
        </div>
      )}
      {feedback && (
        <div className="rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-sm text-emerald-800">
          {feedback}
        </div>
      )}

      {visibleList.length === 0 ? (
        <div className="rounded-xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-500">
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
                className="rounded-xl border border-slate-200 bg-white p-5 shadow-xs space-y-4"
              >
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="rounded-md bg-[#e6eff8] px-2.5 py-0.5 font-mono text-xs font-semibold text-[#0f4c81]">
                        {req.actionType}
                      </span>
                      <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-semibold text-slate-800">
                        {req.status}
                      </span>
                      <span className="font-mono text-xs text-slate-500">
                        {m.approvals.operationId}: {req.operationId} · v{req.version}
                      </span>
                    </div>
                    <div className="mt-1.5 text-xs text-slate-600">
                      <span>
                        {m.approvals.requester}:{" "}
                        <strong className="font-mono text-slate-800">{req.requesterSub}</strong>
                      </span>
                      {req.approverSub && (
                        <span className="ml-4">
                          {m.approvals.approver}:{" "}
                          <strong className="font-mono text-slate-800">{req.approverSub}</strong>
                        </span>
                      )}
                    </div>
                  </div>
                </div>

                <div>
                  <div className="mb-1 text-xs font-medium text-slate-500">
                    {m.approvals.payloadPreview}
                  </div>
                  <pre className="max-h-48 overflow-auto rounded-lg border border-slate-200 bg-slate-900 p-3 font-mono text-xs text-slate-100">
                    {formatJson(req.payloadJson)}
                  </pre>
                </div>

                {req.decisionReason && (
                  <div className="rounded-lg bg-slate-50 px-3 py-2 text-xs text-slate-700">
                    {req.decisionReason}
                  </div>
                )}

                {isPending && (
                  <div className="space-y-2 border-t border-slate-100 pt-3">
                    {isSelfRequest && (
                      <div className="flex items-center gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900">
                        <ShieldBan className="h-4 w-4 shrink-0" />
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
                        className="min-w-60 flex-1 rounded-lg border border-slate-300 px-3 py-1.5 text-sm"
                      />
                      <button
                        type="button"
                        data-testid={`approve-btn-${req.operationId}`}
                        disabled={currentUser === null || isSelfRequest || busyId === req.id}
                        title={isSelfRequest ? m.approvals.sodDisabledHint : undefined}
                        onClick={() => void handleDecision(req, "approve")}
                        className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-700 px-3.5 py-1.5 text-sm font-medium text-white hover:bg-emerald-800 disabled:cursor-not-allowed disabled:bg-slate-300 disabled:text-slate-600"
                      >
                        <CheckCircle2 className="h-4 w-4" />
                        {m.approvals.approveButton}
                      </button>
                      <button
                        type="button"
                        data-testid={`reject-btn-${req.operationId}`}
                        disabled={busyId === req.id}
                        onClick={() => void handleDecision(req, "reject")}
                        className="inline-flex items-center gap-1.5 rounded-lg border border-rose-300 bg-rose-50 px-3.5 py-1.5 text-sm font-medium text-rose-700 hover:bg-rose-100 disabled:opacity-50"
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
