import { cn } from "../../lib/utilities/cn";

interface BrandLogoProps {
  compact?: boolean;
  inverted?: boolean;
  className?: string;
}

export function BrandLogo({ compact = false, inverted = false, className }: BrandLogoProps) {
  return (
    <span className={cn("inline-flex items-center gap-2.5 select-none", className)}>
      <img src="/ism-mark.svg" width="34" height="34" alt={compact ? "iSM Timetables" : ""} className="shrink-0 rounded-[10px] dark:ring-1 dark:ring-white/20" />
      {!compact && (
        <span
          className={cn(
            "text-[16px] font-bold tracking-[-0.03em] whitespace-nowrap",
            inverted ? "text-white" : "text-[var(--ism-text)]"
          )}
        >
          <span className={inverted ? "text-white" : "text-[var(--ism-primary-text)]"}>iSM</span> Timetables
        </span>
      )}
    </span>
  );
}
