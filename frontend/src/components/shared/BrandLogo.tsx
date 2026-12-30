import { cn } from "../../lib/utilities/cn";

export function BrandLogo({
  compact = false,
  className,
  inverted = false,
}: {
  compact?: boolean;
  className?: string;
  inverted?: boolean;
}) {
  return (
    <span className={cn("inline-flex items-center gap-2.5 select-none", className)}>
      <img
        src="/ism-mark.svg"
        width="32"
        height="32"
        alt={compact ? "iSM Timetables" : ""}
        className="shrink-0 rounded-[8px] dark:ring-1 dark:ring-white/20"
      />
      {!compact && (
        <span
          className={cn(
            "text-[15.5px] font-bold tracking-[-0.03em] whitespace-nowrap",
            inverted ? "text-white" : "text-[var(--ism-text)]"
          )}
        >
          <span className={inverted ? "text-blue-300" : "text-[var(--ism-primary-text)]"}>iSM</span>{" "}
          Timetables
        </span>
      )}
    </span>
  );
}
