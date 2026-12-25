import { useState } from "react";

export interface QtsBrandMarkProps {
  size?: number;
  className?: string;
}

export function QtsBrandMark({ size = 34, className = "" }: QtsBrandMarkProps) {
  const [imgFailed, setImgFailed] = useState(false);

  return (
    <span
      role="img"
      aria-label="Logo QTS"
      style={{ width: size, height: size }}
      className={`inline-flex shrink-0 items-center justify-center overflow-hidden rounded-[8px] border border-[var(--border-subtle)] bg-[#091423] ${className}`}
    >
      {imgFailed ? (
        <span className="text-sm font-semibold text-[#618DC9]">Q</span>
      ) : (
        <img
          src="/qts-logo.png"
          alt=""
          width={size}
          height={size}
          className="h-full w-full object-contain p-0.5"
          onError={() => setImgFailed(true)}
        />
      )}
    </span>
  );
}
