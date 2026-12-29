import type { ReactNode } from "react";

interface ScopeBannerProps {
  eyebrow: string;
  title: string;
  subtitle?: string;
  badges?: ReactNode;
  actions?: ReactNode;
}

export function ScopeBanner({
  eyebrow,
  title,
  subtitle,
  badges,
  actions
}: ScopeBannerProps) {
  return (
    <div className="apple-scope-banner">
      <div className="min-w-0 space-y-0.5">
        <div className="text-[11px] font-semibold uppercase tracking-wider text-[var(--text-muted)]">
          {eyebrow}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <span className="truncate text-base font-semibold text-[var(--text-primary)]">
            {title}
          </span>
          {badges}
        </div>
        {subtitle && (
          <div className="truncate text-xs text-[var(--text-secondary)]">{subtitle}</div>
        )}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
}
