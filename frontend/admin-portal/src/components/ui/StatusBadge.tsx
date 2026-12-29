export type BadgeTone = "green" | "amber" | "red" | "blue" | "neutral";

interface StatusBadgeProps {
  tone: BadgeTone;
  label: string;
  dot?: boolean;
  title?: string;
  className?: string;
}

export function StatusBadge({
  tone,
  label,
  dot = false,
  title,
  className = ""
}: StatusBadgeProps) {
  return (
    <span title={title} className={`wm-pill wm-pill-${tone} ${className}`}>
      {dot && <span className={`wm-dot wm-dot-${tone}`} aria-hidden="true" />}
      {label}
    </span>
  );
}
