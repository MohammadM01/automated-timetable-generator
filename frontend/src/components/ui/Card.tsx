import React from "react";
import { cn } from "../../lib/utilities/cn";

export function Card({ className, ...props }: React.HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={cn(
        "rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] shadow-[var(--ism-shadow-xs)]",
        className
      )}
      {...props}
    />
  );
}

export interface BadgeProps extends React.HTMLAttributes<HTMLSpanElement> {
  tone?: "neutral" | "brand" | "success" | "warning" | "danger" | "info";
}

const badgeTones: Record<NonNullable<BadgeProps["tone"]>, string> = {
  neutral: "bg-[var(--ism-surface-muted)] text-[var(--ism-text-secondary)] border-[var(--ism-border)]",
  brand: "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)] border-[var(--ism-primary)]/20",
  success: "bg-[var(--ism-success-bg)] text-[var(--ism-success)] border-[var(--ism-success-border)]",
  warning: "bg-[var(--ism-warning-bg)] text-[var(--ism-warning)] border-[var(--ism-warning-border)]",
  danger: "bg-[var(--ism-danger-bg)] text-[var(--ism-danger)] border-[var(--ism-danger-border)]",
  info: "bg-[var(--ism-info-bg)] text-[var(--ism-info)] border-[var(--ism-info-border)]",
};

export function Badge({ tone = "neutral", className, ...props }: BadgeProps) {
  return (
    <span
      className={cn(
        "inline-flex items-center gap-1 rounded-md border px-2 py-0.5 text-[11.5px] font-medium whitespace-nowrap leading-tight",
        badgeTones[tone],
        className
      )}
      {...props}
    />
  );
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn("ism-skeleton rounded-md", className)} aria-hidden="true" />;
}
