import { useEffect, useId, useRef } from "react";
import { AlertMarkIcon } from "./Icons";

export interface ConfirmDialogProps {
  open: boolean;
  title: string;
  description: string;
  confirmLabel: string;
  cancelLabel: string;
  destructive?: boolean;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

export function ConfirmDialog({
  open,
  title,
  description,
  confirmLabel,
  cancelLabel,
  destructive = true,
  busy = false,
  onConfirm,
  onCancel
}: ConfirmDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descId = useId();

  useEffect(() => {
    const el = dialogRef.current;
    if (!el) return;
    if (open) {
      if (!el.open) {
        if (typeof el.showModal === "function") {
          el.showModal();
        } else {
          el.setAttribute("open", "");
        }
      }
    } else if (el.open) {
      if (typeof el.close === "function") {
        el.close();
      } else {
        el.removeAttribute("open");
      }
    }
  }, [open]);

  if (!open) {
    return null;
  }

  return (
    <dialog
      ref={dialogRef}
      {...({ closedby: "closerequest" } as Record<string, string>)}
      aria-labelledby={titleId}
      aria-describedby={descId}
      data-testid="confirm-action-dialog"
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) {
          onCancel();
        }
      }}
      className="wm-dialog"
    >
      <div className="p-6 space-y-4">
        <div className="flex items-start gap-3">
          {destructive && (
            <span className="mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-[var(--sem-red-border)] bg-[var(--sem-red-bg)] text-[var(--sem-red-text)]">
              <AlertMarkIcon className="h-4 w-4" />
            </span>
          )}
          <div className="min-w-0 space-y-1.5">
            <h1 id={titleId} className="m-0 text-base font-semibold text-[var(--text-primary)]">
              {title}
            </h1>
            <p id={descId} className="m-0 text-sm leading-relaxed text-[var(--text-secondary)]">
              {description}
            </p>
          </div>
        </div>

        <div className="flex flex-wrap justify-end gap-2 border-t border-[var(--border-subtle)] pt-4">
          {/* Safe action receives autofocus per modern-web-guidance: dialog */}
          <button
            type="button"
            autoFocus
            disabled={busy}
            data-testid="confirm-dialog-cancel"
            onClick={onCancel}
            className="wm-btn-secondary"
          >
            {cancelLabel}
          </button>
          <button
            type="button"
            disabled={busy}
            data-testid="confirm-dialog-confirm"
            onClick={onConfirm}
            className={destructive ? "wm-btn-danger-solid" : "wm-btn-primary"}
          >
            {confirmLabel}
          </button>
        </div>
      </div>
    </dialog>
  );
}
