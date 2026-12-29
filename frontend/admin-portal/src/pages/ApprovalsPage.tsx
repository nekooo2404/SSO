import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { apiClient } from "../api/client";
import type { AdminMeResponse, ApprovalRequestResponse } from "../api/types";
import { ConfirmDialog } from "../components/ConfirmDialog";
import {
  CheckMarkIcon,
  CloseMarkIcon,
  RefreshArrowsIcon
} from "../components/Icons";
import { SegmentedControl } from "../components/ui/SegmentedControl";
import { StatusBadge } from "../components/ui/StatusBadge";
import {
  statusDotClass,
  statusLabel,
  statusPillClass
} from "../components/statusStyles";
import { partitionApprovals, summarizeApproval } from "../domain/approvals";
import { formatVietnamDateTime } from "../domain/audit";
import { messages, type Locale } from "../i18n/messages";

interface ApprovalsPageProps {
  locale: Locale;
  currentUser: AdminMeResponse | null;
}

type ApprovalTab = "needs-me" | "submitted" | "decided";

function formatJson(raw: string): string {
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
}

export function ApprovalsPage({ locale, currentUser }: ApprovalsPageProps) {
  const isVi = locale === "vi";
  const m = messages[locale];
  const [requests, setRequests] = useState<ApprovalRequestResponse[]>([]);
  const [tab, setTab] = useState<ApprovalTab>("needs-me");
  const initialTabSelected = useRef(false);
  const [reasons, setReasons] = useState<Record<string, string>>({});
  const [reasonErrors, setReasonErrors] = useState<Record<string, string>>({});
  const [confirmApproveReq, setConfirmApproveReq] = useState<ApprovalRequestResponse | null>(null);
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
      if (!initialTabSelected.current) {
        const split = partitionApprovals(list, currentUser);
        if (split.needsMyApproval.length === 0 && split.submittedByMe.length > 0) {
          setTab("submitted");
        }
        initialTabSelected.current = true;
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to load approval requests");
    } finally {
      setLoading(false);
    }
  }, [currentUser]);

  useEffect(() => {
    void load();
  }, [load]);

  const partitioned = useMemo(
    () => partitionApprovals(requests, currentUser),
    [requests, currentUser]
  );

  const visibleList =
    tab === "needs-me"
      ? partitioned.needsMyApproval
      : tab === "submitted"
        ? partitioned.submittedByMe
        : partitioned.decided;

  async function executeApprove(req: ApprovalRequestResponse) {
    setBusyId(req.id);
    setError(null);
    setFeedback(null);
    try {
      await apiClient.approveRequest(req.id, {
        expectedVersion: req.version,
        reason: reasons[req.id]?.trim() || undefined
      });
      setConfirmApproveReq(null);
      setFeedback(
        isVi
          ? `Đã phê duyệt: ${summarizeApproval(req, locale, currentUser).actionTitle}`
          : `${m.approvals.approvedSuccess}: ${summarizeApproval(req, locale, currentUser).actionTitle}`
      );
      await load();
    } catch (err) {
      setConfirmApproveReq(null);
      setError(err instanceof Error ? err.message : "Approval failed");
    } finally {
      setBusyId(null);
    }
  }

  async function handleReject(req: ApprovalRequestResponse) {
    const trimmed = (reasons[req.id] ?? "").trim();
    if (!trimmed) {
      setReasonErrors((prev) => ({
        ...prev,
        [req.id]: isVi
          ? "Vui lòng nhập lý do từ chối cụ thể để người gửi nắm rõ."
          : "Please enter a concrete rejection reason."
      }));
      return;
    }
    setReasonErrors((prev) => {
      const next = { ...prev };
      delete next[req.id];
      return next;
    });
    setBusyId(req.id);
    setError(null);
    setFeedback(null);
    try {
      await apiClient.rejectRequest(req.id, {
        expectedVersion: req.version,
        reason: trimmed
      });
      setFeedback(
        isVi
          ? `Đã từ chối: ${summarizeApproval(req, locale, currentUser).actionTitle}`
          : `${m.approvals.rejectedSuccess}: ${summarizeApproval(req, locale, currentUser).actionTitle}`
      );
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Rejection failed");
    } finally {
      setBusyId(null);
    }
  }

  async function handleWithdraw(req: ApprovalRequestResponse) {
    setBusyId(req.id);
    setError(null);
    setFeedback(null);
    try {
      await apiClient.withdrawRequest(req.id, {
        expectedVersion: req.version,
        reason: reasons[req.id]?.trim() || undefined
      });
      setFeedback(
        isVi
          ? `Đã rút yêu cầu: ${summarizeApproval(req, locale, currentUser).targetHeadline}`
          : `Request withdrawn: ${summarizeApproval(req, locale, currentUser).targetHeadline}`
      );
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Withdraw failed");
    } finally {
      setBusyId(null);
    }
  }

  const confirmSummary = confirmApproveReq
    ? summarizeApproval(confirmApproveReq, locale, currentUser)
    : null;

  return (
    <div className="wm-enter space-y-6">
      <div className="flex items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4 sm:items-end sm:pb-5">
        <div className="min-w-0">
          <h1 className="font-editorial m-0 text-xl font-semibold text-[var(--text-primary)] sm:text-3xl">
            {isVi ? "Phê duyệt 2 lớp" : m.approvals.title}
          </h1>
          <p className="mt-1 mb-0 text-xs sm:text-sm text-[var(--text-secondary)]">
            {isVi
              ? "Tách rõ yêu cầu đến lượt bạn xem xét và yêu cầu do bạn gửi đang chờ quản trị viên khác phê duyệt."
              : "Separates requests awaiting your review from requests you submitted for peer approval."}
          </p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          className="wm-btn-secondary shrink-0 px-3 text-xs sm:text-sm"
        >
          <RefreshArrowsIcon
            className={`h-4 w-4 text-[var(--text-secondary)] ${loading ? "animate-spin" : ""}`}
          />
          <span className="hidden sm:inline">{m.common.refresh}</span>
        </button>
      </div>

      <SegmentedControl<ApprovalTab>
        ariaLabel={isVi ? "Phân loại yêu cầu phê duyệt" : "Approval categories"}
        value={tab}
        onChange={setTab}
        options={[
          {
            value: "needs-me",
            label: isVi ? "Cần tôi duyệt" : "Needs my review",
            badge: partitioned.needsMyApproval.length
          },
          {
            value: "submitted",
            label: isVi ? "Tôi đã gửi" : "Submitted by me",
            badge: partitioned.submittedByMe.length
          },
          {
            value: "decided",
            label: isVi ? "Đã xử lý" : "Decided",
            badge: partitioned.decided.length
          }
        ]}
      />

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
        <div className="ws-ledger p-10 text-center space-y-3">
          <div className="text-sm font-medium text-[var(--text-primary)]">
            {loading
              ? m.common.loading
              : tab === "needs-me"
                ? isVi
                  ? "Không có yêu cầu nào đang chờ bạn phê duyệt."
                  : "No requests awaiting your approval."
                : tab === "submitted"
                  ? isVi
                    ? "Bạn chưa có yêu cầu nào đang chờ người khác duyệt."
                    : "You have no pending requests awaiting peer review."
                  : isVi
                    ? "Chưa có yêu cầu nào được xử lý."
                    : "No requests have been decided yet."}
          </div>
          {!loading &&
            tab === "decided" &&
            (partitioned.needsMyApproval.length > 0 || partitioned.submittedByMe.length > 0) && (
              <button
                type="button"
                onClick={() =>
                  setTab(partitioned.needsMyApproval.length > 0 ? "needs-me" : "submitted")
                }
                className="wm-btn-secondary text-xs"
              >
                {isVi ? "Xem yêu cầu đang chờ" : "View pending requests"}
              </button>
            )}
        </div>
      ) : (
        <div className="ws-ledger">
          {visibleList.map((req) => {
            const summary = summarizeApproval(req, locale, currentUser);
            const isPending = req.status === "PENDING";
            const reasonInputId = `approval-reason-${req.id}`;
            const inlineReasonErr = reasonErrors[req.id];

            return (
              <article
                key={req.id}
                data-testid={`approval-card-${req.operationId}`}
                className="ws-ledger-item p-4 sm:p-6 space-y-4"
              >
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="min-w-0 space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2">
                      {isPending ? (
                        summary.isSelfRequest ? (
                          <StatusBadge
                            tone="amber"
                            dot
                            label={
                              isVi
                                ? "Chờ quản trị viên khác duyệt"
                                : "Awaiting another admin"
                            }
                          />
                        ) : (
                          <StatusBadge
                            tone="blue"
                            dot
                            label={isVi ? "Đến lượt bạn xem xét" : "Your turn to review"}
                          />
                        )
                      ) : (
                        <span
                          title={req.status}
                          className={`wm-pill ${statusPillClass(req.status)}`}
                        >
                          <span
                            className={`wm-dot ${statusDotClass(req.status)}`}
                            aria-hidden="true"
                          />
                          {req.status === "WITHDRAWN"
                            ? isVi
                              ? "Đã rút yêu cầu"
                              : "Withdrawn"
                            : statusLabel(req.status, locale)}
                        </span>
                      )}
                      {summary.unitLabel && (
                        <StatusBadge tone="neutral" label={summary.unitLabel} />
                      )}
                      <span className="text-xs text-[var(--text-muted)] tabular-nums">
                        {formatVietnamDateTime(req.createdAt)}
                      </span>
                    </div>

                    <h2 className="m-0 text-base font-semibold text-[var(--text-primary)]">
                      {summary.actionTitle} — {summary.targetHeadline}
                    </h2>

                    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-[var(--text-secondary)]">
                      {summary.targetEmail && <span>{summary.targetEmail}</span>}
                      <span>
                        {isVi ? "Người gửi" : "Requester"}:{" "}
                        <strong className="font-medium text-[var(--text-primary)]">
                          {summary.requesterLabel}
                        </strong>
                      </span>
                      {summary.approverLabel && (
                        <span>
                          {isVi ? "Người xử lý" : "Reviewer"}:{" "}
                          <strong className="font-medium text-[var(--text-primary)]">
                            {summary.approverLabel}
                          </strong>
                        </span>
                      )}
                    </div>

                    <div className="text-xs font-medium text-[var(--text-body)]">
                      {summary.executionStateNote}
                    </div>
                  </div>
                </div>

                {req.decisionReason && (
                  <div className="qts-inset rounded-lg px-3.5 py-2 text-xs text-[var(--text-body)]">
                    <span className="font-medium text-[var(--text-secondary)]">
                      {isVi ? "Ghi chú / Lý do:" : "Note / Reason:"}{" "}
                    </span>
                    {req.decisionReason}
                  </div>
                )}

                <details className="qts-details">
                  <summary>
                    {isVi ? "Chi tiết kỹ thuật & mã tham chiếu" : "Technical payload & reference"}
                  </summary>
                  <div className="space-y-2 text-xs">
                    <div className="font-mono text-[var(--text-muted)]">
                      operationId: {req.operationId}
                    </div>
                    <pre className="m-0 max-h-48 overflow-auto font-mono text-xs text-[var(--text-body)]">
                      {formatJson(req.payloadJson)}
                    </pre>
                  </div>
                </details>

                {/* Requester-only view: NEVER show Approve/Reject */}
                {isPending && summary.isSelfRequest && (
                  <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--border-subtle)] pt-4">
                    <p className="m-0 text-xs text-[var(--text-secondary)]">
                      {isVi
                        ? "Theo quy tắc phê duyệt 2 lớp, bạn không thể tự phê duyệt yêu cầu do chính mình gửi."
                        : "Under 4-eyes governance, another eligible administrator must review your request."}
                    </p>
                    {summary.canWithdraw && (
                      <button
                        type="button"
                        data-testid={`withdraw-btn-${req.operationId}`}
                        disabled={busyId === req.id}
                        onClick={() => void handleWithdraw(req)}
                        className="wm-btn-secondary h-9 px-3.5 text-xs"
                      >
                        {busyId === req.id
                          ? isVi
                            ? "Đang rút..."
                            : "Withdrawing..."
                          : isVi
                            ? "Rút yêu cầu"
                            : "Withdraw request"}
                      </button>
                    )}
                  </div>
                )}

                {/* Approver view: mandatory reason for Reject + impact confirmation for Approve */}
                {isPending && !summary.isSelfRequest && summary.canApprove && (
                  <div className="space-y-3 border-t border-[var(--border-subtle)] pt-4">
                    <div className="flex flex-col gap-2.5 sm:flex-row sm:flex-wrap sm:items-end">
                      <div className="w-full sm:min-w-64 sm:flex-1">
                        <label
                          htmlFor={reasonInputId}
                          className="mb-1 block text-xs font-medium text-[var(--text-secondary)]"
                        >
                          {isVi
                            ? "Lý do / Ghi chú quyết định (bắt buộc khi Từ chối)"
                            : "Decision note (required when rejecting)"}
                        </label>
                        <input
                          id={reasonInputId}
                          name="reason"
                          type="text"
                          value={reasons[req.id] ?? ""}
                          onChange={(e) => {
                            const val = e.target.value;
                            setReasons((prev) => ({ ...prev, [req.id]: val }));
                            if (val.trim() && inlineReasonErr) {
                              setReasonErrors((prev) => {
                                const next = { ...prev };
                                delete next[req.id];
                                return next;
                              });
                            }
                          }}
                          placeholder={
                            isVi
                              ? "Ví dụ: Đã xác minh biên bản nghỉ việc / Sai thông tin nhân sự..."
                              : "e.g., Verified offboarding ticket / Incorrect account..."
                          }
                          className="wm-input py-1.5"
                        />
                        {inlineReasonErr && (
                          <div role="alert" className="mt-1 text-xs font-medium text-[var(--sem-red-text)]">
                            {inlineReasonErr}
                          </div>
                        )}
                      </div>
                      <div className="grid grid-cols-2 gap-2 w-full sm:flex sm:w-auto sm:items-center">
                        <button
                          type="button"
                          data-testid={`reject-btn-${req.operationId}`}
                          disabled={busyId === req.id}
                          onClick={() => void handleReject(req)}
                          className="wm-btn-danger w-full sm:w-auto py-2 px-3.5 text-xs sm:text-sm"
                        >
                          <CloseMarkIcon className="h-4 w-4" />
                          {isVi ? "Từ chối" : "Reject"}
                        </button>
                        <button
                          type="button"
                          data-testid={`approve-btn-${req.operationId}`}
                          disabled={currentUser === null || busyId === req.id}
                          onClick={() => setConfirmApproveReq(req)}
                          className="wm-btn-primary w-full sm:w-auto py-2 text-xs sm:text-sm"
                        >
                          <CheckMarkIcon className="h-4 w-4" />
                          {isVi ? "Xem tác động & Duyệt" : "Review & Approve"}
                        </button>
                      </div>
                    </div>
                  </div>
                )}
              </article>
            );
          })}
        </div>
      )}

      <ConfirmDialog
        open={confirmApproveReq !== null}
        title={confirmSummary?.confirmApproveLabel ?? (isVi ? "Xác nhận phê duyệt" : "Confirm approval")}
        description={
          confirmApproveReq && confirmSummary
            ? isVi
              ? `${confirmApproveReq.actionImpactSummary ?? confirmSummary.actionTitle}. Đối tượng: ${confirmSummary.targetHeadline}${
                  confirmSummary.unitLabel ? ` · Đơn vị ${confirmSummary.unitLabel}` : ""
                }. Người gửi: ${confirmSummary.requesterLabel}. Thao tác này sẽ được thực thi ngay sau khi bạn xác nhận.`
              : `${confirmSummary.actionTitle} for ${confirmSummary.targetHeadline}. Submitted by ${confirmSummary.requesterLabel}. This action executes immediately upon confirmation.`
            : ""
        }
        confirmLabel={confirmSummary?.confirmApproveLabel ?? (isVi ? "Phê duyệt" : "Approve")}
        cancelLabel={isVi ? "Quay lại" : "Back"}
        destructive={
          confirmApproveReq?.actionType === "USER_DELETE" ||
          confirmApproveReq?.actionType === "TENANT_DELETE" ||
          confirmApproveReq?.actionType === "APP_OFFBOARD"
        }
        busy={confirmApproveReq !== null && busyId === confirmApproveReq.id}
        onCancel={() => setConfirmApproveReq(null)}
        onConfirm={() => {
          if (confirmApproveReq) {
            void executeApprove(confirmApproveReq);
          }
        }}
      />
    </div>
  );
}
