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
  preventDismiss?: boolean;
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
  preventDismiss = false,
  onClose,
  children
}: ModalDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const openedAtRef = useRef<number>(0);
  const closingExplicitlyRef = useRef<boolean>(false);
  const reopenCountRef = useRef<number>(0);
  const titleId = useId();

  function handleExplicitClose() {
    if (preventDismiss) return;
    closingExplicitlyRef.current = true;
    onClose();
  }

  useEffect(() => {
    const el = dialogRef.current;
    if (!el) return;
    if (open) {
      closingExplicitlyRef.current = false;
      reopenCountRef.current = 0;
      openedAtRef.current = typeof performance !== "undefined" ? performance.now() : Date.now();
      if (!el.open) {
        try {
          if (typeof el.showModal === "function") {
            el.showModal();
          } else {
            el.setAttribute("open", "");
          }
        } catch {
          el.setAttribute("open", "");
        }
        if (!el.open) {
          el.setAttribute("open", "");
        }
      }
    }
  }, [open]);

  if (!open) {
    return null;
  }

  return (
    <dialog
      ref={dialogRef}
      {...({ closedby: preventDismiss ? "none" : "any" } as Record<string, string>)}
      aria-labelledby={titleId}
      data-testid={testId}
      onCancel={(e) => {
        e.preventDefault();
        handleExplicitClose();
      }}
      onClose={() => {
        if (closingExplicitlyRef.current) {
          return;
        }
        if (open && preventDismiss) {
          const el = dialogRef.current;
          if (el && !el.open) {
            try {
              el.showModal();
            } catch {
              el.setAttribute("open", "");
            }
          }
          return;
        }
        const now = typeof performance !== "undefined" ? performance.now() : Date.now();
        // Guard against spurious same-tap light-dismiss on mobile Chrome 134+ when opening via a fixed bottom button
        if (open && reopenCountRef.current < 1 && now - openedAtRef.current < 200) {
          reopenCountRef.current += 1;
          const el = dialogRef.current;
          if (el && !el.open) {
            try {
              el.showModal();
            } catch {
              el.setAttribute("open", "");
            }
          }
          return;
        }
        onClose();
      }}
      onClick={(e) => {
        if (preventDismiss) return;
        const dialog = dialogRef.current;
        if (!dialog || e.target !== dialog) return;
        const now = typeof performance !== "undefined" ? performance.now() : Date.now();
        if (now - openedAtRef.current < 200) return;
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
          handleExplicitClose();
        }
      }}
      className={`wm-dialog ${SIZE_CLASS[size]}`}
    >
      <div className="flex items-start justify-between gap-4 border-b border-[var(--border-subtle)] bg-[var(--surface-inset)] px-5 py-4 sm:px-6 shrink-0">
        <div className="min-w-0">
          <h2 id={titleId} className="m-0 text-base font-semibold text-[var(--text-primary)] tabular-nums">
            {title}
          </h2>
          {subtitle && <p className="mt-0.5 mb-0 text-xs text-[var(--text-secondary)]">{subtitle}</p>}
        </div>
        <button
          type="button"
          onClick={handleExplicitClose}
          aria-label={closeLabel}
          data-testid={testId ? `${testId}-close` : undefined}
          className="inline-flex h-10 w-10 sm:h-8 sm:w-8 shrink-0 items-center justify-center rounded-lg border border-transparent text-[var(--text-secondary)] hover:border-[var(--border-subtle)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] transition-colors cursor-pointer"
        >
          <CloseMarkIcon className="h-4 w-4" />
        </button>
      </div>
      <div className="overflow-y-auto px-5 py-4 sm:px-6 sm:py-5 flex-auto min-h-0">{children}</div>
    </dialog>
  );
}
