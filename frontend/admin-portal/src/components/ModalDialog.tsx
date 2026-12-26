import { type ReactNode, useEffect, useId, useRef } from "react";
import { CloseMarkIcon } from "./Icons";

export type ModalDialogSize = "md" | "lg" | "xl";

export interface ModalDialogProps {
  open: boolean;
  title: ReactNode;
  subtitle?: ReactNode;
  size?: ModalDialogSize;
  closeLabel?: string;
  testId?: string;
  onClose: () => void;
  children: ReactNode;
}

const SIZE_CLASS: Record<ModalDialogSize, string> = {
  md: "wm-dialog-md",
  lg: "wm-dialog-lg",
  xl: "wm-dialog-xl"
};

export function ModalDialog({
  open,
  title,
  subtitle,
  size = "md",
  closeLabel = "Close",
  testId,
  onClose,
  children
}: ModalDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();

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
      {...({ closedby: "any" } as Record<string, string>)}
      aria-labelledby={titleId}
      data-testid={testId}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClose={() => {
        onClose();
      }}
      onClick={(e) => {
        const dialog = dialogRef.current;
        if (!dialog || e.target !== dialog) return;
        // Fallback for browsers without native <dialog closedby="any"> support (e.g. Safari)
        const hasNativeClosedBy =
          typeof HTMLDialogElement !== "undefined" && "closedBy" in HTMLDialogElement.prototype;
        if (hasNativeClosedBy) return;
        const rect = dialog.getBoundingClientRect();
        const isInsideContent =
          rect.width > 0 &&
          rect.height > 0 &&
          rect.top <= e.clientY &&
          e.clientY <= rect.top + rect.height &&
          rect.left <= e.clientX &&
          e.clientX <= rect.left + rect.width;
        if (!isInsideContent) {
          onClose();
        }
      }}
      className={`wm-dialog ${SIZE_CLASS[size]}`}
    >
      <div className="flex items-start justify-between gap-4 border-b border-[var(--border-subtle)] bg-[var(--surface-inset)] px-6 py-4 shrink-0">
        <div className="min-w-0">
          <h2 id={titleId} className="m-0 text-base font-semibold text-[var(--text-primary)] tabular-nums">
            {title}
          </h2>
          {subtitle && <p className="mt-0.5 mb-0 text-xs text-[var(--text-secondary)]">{subtitle}</p>}
        </div>
        <button
          type="button"
          onClick={onClose}
          aria-label={closeLabel}
          data-testid={testId ? `${testId}-close` : undefined}
          className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-transparent text-[var(--text-secondary)] hover:border-[var(--border-subtle)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] transition-colors cursor-pointer"
        >
          <CloseMarkIcon className="h-4 w-4" />
        </button>
      </div>
      <div className="overflow-y-auto px-6 py-5 flex-1">{children}</div>
    </dialog>
  );
}
