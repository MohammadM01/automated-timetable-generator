import { cn } from "../../lib/utilities/cn";

interface BrandLogoProps {
  compact?: boolean;
  inverted?: boolean;
  className?: string;
}

export function BrandLogo({ compact = false, inverted = false, className }: BrandLogoProps) {
  return (
    <span className={cn("inline-flex items-center gap-2.5 select-none", className)}>
      <svg
        width="30"
        height="30"
        viewBox="0 0 36 36"
        fill="none"
        aria-hidden="true"
        className="shrink-0"
      >
        <rect x="2" y="2" width="32" height="32" rx="9" fill="#4F46E5" />
        <rect x="8" y="8" width="9" height="9" rx="2.2" fill="#FFFFFF" />
        <rect x="19.5" y="8" width="8.5" height="9" rx="2.2" fill="#6EE7C8" />
        <rect x="8" y="19.5" width="9" height="8.5" rx="2.2" fill="#C7D2FE" />
        <rect x="19.5" y="19.5" width="8.5" height="8.5" rx="2.2" fill="#FFFFFF" fillOpacity="0.92" />
      </svg>
      {!compact && (
        <span
          className={cn(
            "text-[16px] font-bold tracking-[-0.03em] whitespace-nowrap",
            inverted ? "text-white" : "text-[var(--ism-text)]"
          )}
        >
          iSM Timetables
        </span>
      )}
    </span>
  );
}
