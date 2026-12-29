import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";

export interface ActionMenuItem {
  id: string;
  label: string;
  onSelect: () => void;
  danger?: boolean;
  disabled?: boolean;
  hidden?: boolean;
  dividerBefore?: boolean;
}

interface ActionMenuProps {
  ariaLabel: string;
  items: ActionMenuItem[];
  triggerLabel?: string;
}

interface MenuCoords {
  top: number;
  left: number;
  placement: "bottom" | "top";
}

const VIEWPORT_MARGIN = 8;
const MENU_GAP = 6;

export function computePopoverCoords(
  triggerRect: Pick<DOMRect, "top" | "bottom" | "left" | "right">,
  menuSize: { width: number; height: number },
  viewport: { width: number; height: number }
): MenuCoords {
  const effectiveWidth = menuSize.width > 0 ? menuSize.width : 220;
  const effectiveHeight = menuSize.height > 0 ? menuSize.height : 160;

  const spaceBelow = viewport.height - triggerRect.bottom - MENU_GAP - VIEWPORT_MARGIN;
  const spaceAbove = triggerRect.top - MENU_GAP - VIEWPORT_MARGIN;
  const openUpward = spaceBelow < effectiveHeight && spaceAbove > spaceBelow;

  const rawTop = openUpward
    ? triggerRect.top - MENU_GAP - effectiveHeight
    : triggerRect.bottom + MENU_GAP;
  const maxTop = Math.max(VIEWPORT_MARGIN, viewport.height - effectiveHeight - VIEWPORT_MARGIN);
  const top = Math.min(Math.max(VIEWPORT_MARGIN, rawTop), maxTop);

  const rawLeft = triggerRect.right - effectiveWidth;
  const maxLeft = Math.max(VIEWPORT_MARGIN, viewport.width - effectiveWidth - VIEWPORT_MARGIN);
  const left = Math.min(Math.max(VIEWPORT_MARGIN, rawLeft), maxLeft);

  return { top, left, placement: openUpward ? "top" : "bottom" };
}

export function ActionMenu({ ariaLabel, items, triggerLabel = "•••" }: ActionMenuProps) {
  const [open, setOpen] = useState(false);
  const [coords, setCoords] = useState<MenuCoords | null>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);

  const visibleItems = items.filter((item) => !item.hidden);

  const updatePosition = useCallback(() => {
    const triggerEl = triggerRef.current;
    if (!triggerEl) return;
    const triggerRect = triggerEl.getBoundingClientRect();
    const menuEl = menuRef.current;
    const menuWidth = menuEl ? menuEl.offsetWidth || menuEl.getBoundingClientRect().width : 220;
    const menuHeight = menuEl ? menuEl.offsetHeight || menuEl.getBoundingClientRect().height : 160;
    setCoords(
      computePopoverCoords(
        triggerRect,
        { width: menuWidth, height: menuHeight },
        { width: window.innerWidth, height: window.innerHeight }
      )
    );
  }, []);

  useLayoutEffect(() => {
    if (!open) {
      setCoords(null);
      return;
    }
    updatePosition();
  }, [open, updatePosition, visibleItems.length]);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (e: MouseEvent) => {
      const target = e.target as Node;
      if (
        triggerRef.current?.contains(target) ||
        menuRef.current?.contains(target)
      ) {
        return;
      }
      setOpen(false);
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        setOpen(false);
        triggerRef.current?.focus();
      }
    };
    const onScrollOrResize = (e: Event) => {
      if (menuRef.current && e.target instanceof Node && menuRef.current.contains(e.target)) {
        return;
      }
      updatePosition();
    };
    document.addEventListener("mousedown", onPointerDown);
    window.addEventListener("keydown", onKeyDown);
    window.addEventListener("resize", onScrollOrResize);
    window.addEventListener("scroll", onScrollOrResize, true);
    return () => {
      document.removeEventListener("mousedown", onPointerDown);
      window.removeEventListener("keydown", onKeyDown);
      window.removeEventListener("resize", onScrollOrResize);
      window.removeEventListener("scroll", onScrollOrResize, true);
    };
  }, [open, updatePosition]);

  if (visibleItems.length === 0) {
    return null;
  }

  const menuContent = open ? (
    <div
      ref={menuRef}
      role="menu"
      aria-label={ariaLabel}
      data-placement={coords?.placement ?? "bottom"}
      style={
        coords
          ? { top: `${coords.top}px`, left: `${coords.left}px` }
          : { top: "-9999px", left: "-9999px", visibility: "hidden" }
      }
      className="apple-menu-popover"
    >
      {visibleItems.map((item, idx) => (
        <div key={item.id}>
          {item.dividerBefore && idx > 0 && (
            <div className="my-1 border-t border-[var(--border-subtle)]" />
          )}
          <button
            type="button"
            role="menuitem"
            disabled={item.disabled}
            onClick={() => {
              setOpen(false);
              item.onSelect();
            }}
            className={`apple-menu-item ${item.danger ? "apple-menu-item-danger" : ""}`}
          >
            {item.label}
          </button>
        </div>
      ))}
    </div>
  ) : null;

  return (
    <div className="inline-block">
      <button
        ref={triggerRef}
        type="button"
        aria-label={ariaLabel}
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen((prev) => !prev)}
        className="wm-btn-secondary h-8 min-w-[2.25rem] px-2 text-xs font-semibold"
      >
        {triggerLabel}
      </button>

      {menuContent && typeof document !== "undefined"
        ? createPortal(menuContent, document.body)
        : menuContent}
    </div>
  );
}
