import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { CheckMarkIcon } from "../Icons";

export interface SelectMenuOption {
  value: string;
  label: string;
  description?: string;
  disabled?: boolean;
}

export interface SelectMenuProps {
  id?: string;
  value: string;
  options: SelectMenuOption[];
  onChange: (value: string) => void;
  ariaLabel?: string;
  placeholder?: string;
  disabled?: boolean;
  className?: string;
  testId?: string;
}

export function computeSelectPopoverCoords(
  trigger: { top: number; bottom: number; left: number; width: number },
  menuHeight: number,
  viewport: { width: number; height: number }
): { top: number; left: number; width: number; maxHeight: number; placement: "bottom" | "top" } {
  const margin = 8;
  const gap = 6;
  const clampedWidth = Math.min(Math.max(trigger.width, 168), viewport.width - margin * 2);
  const spaceBelow = viewport.height - trigger.bottom - margin - gap;
  const spaceAbove = trigger.top - margin - gap;
  const idealHeight = Math.min(menuHeight, 280);

  const placement: "bottom" | "top" =
    spaceBelow >= Math.min(idealHeight, 160) || spaceBelow >= spaceAbove ? "bottom" : "top";

  const available = Math.max(120, Math.min(280, placement === "bottom" ? spaceBelow : spaceAbove));
  const actualHeight = Math.min(idealHeight, available);

  let top = placement === "bottom" ? trigger.bottom + gap : trigger.top - gap - actualHeight;
  top = Math.max(margin, Math.min(top, viewport.height - actualHeight - margin));

  let left = trigger.left;
  if (left + clampedWidth > viewport.width - margin) {
    left = viewport.width - margin - clampedWidth;
  }
  left = Math.max(margin, left);

  return { top, left, width: clampedWidth, maxHeight: available, placement };
}

export function SelectMenu({
  id,
  value,
  options,
  onChange,
  ariaLabel,
  placeholder = "—",
  disabled = false,
  className = "",
  testId
}: SelectMenuProps) {
  const [open, setOpen] = useState(false);
  const [activeIndex, setActiveIndex] = useState<number>(-1);
  const [coords, setCoords] = useState<{
    top: number;
    left: number;
    width: number;
    maxHeight: number;
    placement: "bottom" | "top";
  } | null>(null);
  const [portalTarget, setPortalTarget] = useState<HTMLElement | null>(null);

  const triggerRef = useRef<HTMLButtonElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const listboxId = useId();

  const selectedIndex = options.findIndex((o) => o.value === value);
  const selectedOption = selectedIndex >= 0 ? options[selectedIndex] : null;

  const updatePosition = useCallback(() => {
    const triggerEl = triggerRef.current;
    if (!triggerEl) return;
    const rect = triggerEl.getBoundingClientRect();
    const estimatedHeight = Math.min(280, options.length * 36 + 10);
    const measuredHeight = listRef.current?.offsetHeight || estimatedHeight;
    setCoords(
      computeSelectPopoverCoords(
        { top: rect.top, bottom: rect.bottom, left: rect.left, width: rect.width },
        measuredHeight,
        { width: window.innerWidth, height: window.innerHeight }
      )
    );
  }, [options.length]);

  useLayoutEffect(() => {
    if (!open) {
      setCoords(null);
      return;
    }
    if (typeof document !== "undefined") {
      // If rendered inside a native <dialog showModal()>, portal into that dialog
      // so the listbox stays in the browser Top Layer above the dialog.
      const hostDialog = triggerRef.current?.closest("dialog");
      setPortalTarget((hostDialog as HTMLElement | null) ?? document.body);
    }
    setActiveIndex(selectedIndex >= 0 ? selectedIndex : 0);
    updatePosition();
  }, [open, selectedIndex, updatePosition]);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (e: MouseEvent) => {
      const target = e.target as Node;
      if (triggerRef.current?.contains(target) || listRef.current?.contains(target)) {
        return;
      }
      setOpen(false);
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        setOpen(false);
        triggerRef.current?.focus();
      } else if (e.key === "ArrowDown") {
        e.preventDefault();
        setActiveIndex((prev) => {
          for (let i = 1; i <= options.length; i++) {
            const next = (prev + i) % options.length;
            if (!options[next]?.disabled) return next;
          }
          return prev;
        });
      } else if (e.key === "ArrowUp") {
        e.preventDefault();
        setActiveIndex((prev) => {
          for (let i = 1; i <= options.length; i++) {
            const next = (prev - i + options.length) % options.length;
            if (!options[next]?.disabled) return next;
          }
          return prev;
        });
      } else if (e.key === "Home") {
        e.preventDefault();
        const first = options.findIndex((o) => !o.disabled);
        if (first >= 0) setActiveIndex(first);
      } else if (e.key === "End") {
        e.preventDefault();
        for (let i = options.length - 1; i >= 0; i--) {
          if (!options[i]?.disabled) {
            setActiveIndex(i);
            break;
          }
        }
      } else if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        const chosen = options[activeIndex];
        if (chosen && !chosen.disabled) {
          onChange(chosen.value);
          setOpen(false);
          triggerRef.current?.focus();
        }
      } else if (e.key === "Tab") {
        setOpen(false);
      }
    };
    const onReposition = () => updatePosition();

    document.addEventListener("mousedown", onPointerDown);
    document.addEventListener("keydown", onKeyDown, true);
    window.addEventListener("resize", onReposition);
    window.addEventListener("scroll", onReposition, true);
    return () => {
      document.removeEventListener("mousedown", onPointerDown);
      document.removeEventListener("keydown", onKeyDown, true);
      window.removeEventListener("resize", onReposition);
      window.removeEventListener("scroll", onReposition, true);
    };
  }, [open, activeIndex, options, onChange, updatePosition]);

  const popover =
    open && coords && portalTarget
      ? createPortal(
          <div
            ref={listRef}
            id={listboxId}
            role="listbox"
            aria-label={ariaLabel}
            data-placement={coords.placement}
            className="apple-select-popover"
            style={{
              top: `${coords.top}px`,
              left: `${coords.left}px`,
              width: `${coords.width}px`,
              maxHeight: `${coords.maxHeight}px`
            }}
          >
            {options.map((opt, idx) => {
              const isSelected = opt.value === value;
              const isActive = idx === activeIndex;
              return (
                <button
                  key={opt.value}
                  type="button"
                  role="option"
                  aria-selected={isSelected}
                  disabled={opt.disabled}
                  onMouseEnter={() => setActiveIndex(idx)}
                  onClick={() => {
                    if (opt.disabled) return;
                    onChange(opt.value);
                    setOpen(false);
                    triggerRef.current?.focus();
                  }}
                  className={`apple-select-option ${
                    isSelected ? "apple-select-option-selected" : ""
                  } ${isActive ? "apple-select-option-active" : ""}`}
                >
                  <span className="min-w-0 flex-1 truncate text-left">
                    <span className="block truncate">{opt.label}</span>
                    {opt.description && (
                      <span className="block truncate text-[11px] font-normal text-[var(--text-muted)]">
                        {opt.description}
                      </span>
                    )}
                  </span>
                  {isSelected && (
                    <CheckMarkIcon className="h-3.5 w-3.5 shrink-0 text-[var(--accent-primary)]" />
                  )}
                </button>
              );
            })}
          </div>,
          portalTarget
        )
      : null;

  return (
    <>
      <button
        ref={triggerRef}
        id={id}
        type="button"
        role="combobox"
        aria-label={ariaLabel}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? listboxId : undefined}
        data-testid={testId}
        disabled={disabled}
        onClick={() => {
          if (!disabled) setOpen((prev) => !prev);
        }}
        onKeyDown={(e) => {
          if (!open && (e.key === "ArrowDown" || e.key === "ArrowUp")) {
            e.preventDefault();
            setOpen(true);
          }
        }}
        className={`apple-select-trigger ${open ? "apple-select-trigger-open" : ""} ${className}`}
      >
        <span
          className={`min-w-0 flex-1 truncate text-left ${
            selectedOption ? "text-[var(--text-primary)]" : "text-[var(--text-muted)]"
          }`}
        >
          {selectedOption ? selectedOption.label : placeholder}
        </span>
        <svg
          width="14"
          height="14"
          viewBox="0 0 20 20"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.75"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
          className={`shrink-0 text-[var(--text-muted)] transition-transform duration-150 ${
            open ? "rotate-180 text-[var(--accent-primary)]" : ""
          }`}
        >
          <path d="M6 8l4 4 4-4" />
        </svg>
      </button>
      {popover}
    </>
  );
}
