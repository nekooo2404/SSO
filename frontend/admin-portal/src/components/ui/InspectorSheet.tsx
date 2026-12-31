import { useEffect, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { CloseMarkIcon } from "../Icons";

interface InspectorSheetProps {
  open: boolean;
  title: string;
  subtitle?: string;
  scopeBadge?: ReactNode;
  scopeTone?: "unit" | "personal" | "neutral";
  dirty?: boolean;
  onClose: () => void;
  footer?: ReactNode;
  children: ReactNode;
  locale?: "vi" | "en";
}

export function InspectorSheet({
  open,
  title,
  subtitle,
  scopeBadge,
  scopeTone = "neutral",
  dirty = false,
  onClose,
  footer,
  children,
  locale = "vi"
}: InspectorSheetProps) {
  const [confirmDiscard, setConfirmDiscard] = useState(false);

  useEffect(() => {
    if (!open) {
      setConfirmDiscard(false);
      return;
    }
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        if (dirty) {
          setConfirmDiscard(true);
        } else {
          onClose();
        }
      }
    };
    window.addEventListener("keydown", onKeyDown);
    const prevOverflow = typeof document !== "undefined" ? document.body.style.overflow : "";
    if (typeof document !== "undefined") {
      document.body.style.overflow = "hidden";
    }
    return () => {
      window.removeEventListener("keydown", onKeyDown);
      if (typeof document !== "undefined") {
        document.body.style.overflow = prevOverflow;
      }
    };
  }, [open, dirty, onClose]);

  if (!open) {
    return null;
  }

  function requestClose() {
    if (dirty) {
      setConfirmDiscard(true);
    } else {
      onClose();
    }
  }

  const headerAccentClass =
    scopeTone === "unit"
      ? "border-t-2 border-t-[var(--accent-primary)]"
      : scopeTone === "personal"
        ? "border-t-2 border-t-[var(--sem-green-dot)]"
        : "";

  const isVi = locale === "vi";

  const sheetNode = (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={title}
      className="apple-sheet-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget) {
          requestClose();
        }
      }}
    >
      <div className={`apple-sheet-panel ${headerAccentClass}`}>
        <header className="apple-sheet-header">
          <div className="flex items-start justify-between gap-3">
            <div className="min-w-0 space-y-1.5">
              {scopeBadge && <div className="flex flex-wrap items-center gap-2">{scopeBadge}</div>}
              <h2 className="m-0 text-base font-semibold tracking-tight text-[var(--text-primary)] sm:text-lg">
                {title}
              </h2>
              {subtitle && (
                <p className="m-0 text-xs text-[var(--text-secondary)]">{subtitle}</p>
              )}
            </div>
            <button
              type="button"
              onClick={requestClose}
              aria-label={isVi ? "Đóng bảng cấu hình" : "Close inspector"}
              className="wm-btn-secondary h-9 w-9 shrink-0 p-0"
            >
              <CloseMarkIcon className="h-4 w-4" />
            </button>
          </div>

          {confirmDiscard && (
            <div
              role="alert"
              className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-[var(--sem-amber-border)] bg-[var(--sem-amber-bg)] px-3.5 py-2.5 text-xs text-[var(--sem-amber-text)]"
            >
              <span className="font-medium">
                {isVi
                  ? "Bạn đang có thay đổi chưa lưu. Đóng bảng sẽ hủy các chỉnh sửa này."
                  : "You have unsaved changes. Closing will discard your edits."}
              </span>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setConfirmDiscard(false)}
                  className="wm-btn-secondary h-8 px-2.5 text-xs"
                >
                  {isVi ? "Ở lại chỉnh sửa" : "Keep editing"}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setConfirmDiscard(false);
                    onClose();
                  }}
                  className="wm-btn-danger h-8 px-2.5 text-xs"
                >
                  {isVi ? "Bỏ thay đổi" : "Discard"}
                </button>
              </div>
            </div>
          )}
        </header>

        <div className="apple-sheet-body">{children}</div>

        {footer && <footer className="apple-sheet-footer">{footer}</footer>}
      </div>
    </div>
  );

  if (typeof document !== "undefined") {
    return createPortal(sheetNode, document.body);
  }
  return sheetNode;
}
