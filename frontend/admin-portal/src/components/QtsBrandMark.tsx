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
      className={`inline-flex shrink-0 items-center justify-center ${className}`}
    >
      {imgFailed ? (
        <span className="flex h-full w-full items-center justify-center rounded-[8px] bg-[#091423] text-sm font-semibold text-[#618DC9]">
          Q
        </span>
      ) : (
        <img
          src="/qts-logo.png"
          alt=""
          width={size}
          height={size}
          className="h-full w-full object-contain"
          onError={() => setImgFailed(true)}
        />
      )}
    </span>
  );
}
