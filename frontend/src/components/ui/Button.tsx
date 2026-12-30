import React from "react";
import { Loader2 } from "lucide-react";
import { cn } from "../../lib/utilities/cn";

export interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: "primary" | "secondary" | "ghost" | "danger" | "outline";
  size?: "sm" | "md" | "lg" | "icon";
  loading?: boolean;
}

const variantClasses: Record<NonNullable<ButtonProps["variant"]>, string> = {
  primary:
    "bg-[var(--ism-primary)] text-[var(--ism-primary-ink)] border border-transparent hover:bg-[var(--ism-primary-hover)] shadow-[var(--ism-shadow-xs)] active:scale-[0.985]",
  secondary:
    "bg-[var(--ism-surface-muted)] text-[var(--ism-text)] border border-[var(--ism-border)] hover:border-[var(--ism-border-strong)] hover:bg-[var(--ism-border)]/50 active:scale-[0.985]",
  outline:
    "bg-[var(--ism-surface)] text-[var(--ism-text)] border border-[var(--ism-border)] hover:border-[var(--ism-border-strong)] hover:bg-[var(--ism-surface-muted)]/70 shadow-[var(--ism-shadow-xs)] active:scale-[0.985]",
  ghost:
    "bg-transparent text-[var(--ism-text-secondary)] border border-transparent hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]",
  danger:
    "bg-[var(--ism-danger)] text-white border border-transparent hover:opacity-92 shadow-[var(--ism-shadow-xs)] active:scale-[0.985]",
};

const sizeClasses: Record<NonNullable<ButtonProps["size"]>, string> = {
  sm: "min-h-9 px-3 text-[13px] rounded-md gap-1.5",
  md: "min-h-10 px-3.5 text-[14px] rounded-lg gap-2",
  lg: "min-h-11 px-4.5 text-[14px] rounded-lg gap-2",
  icon: "h-9 w-9 p-0 rounded-lg",
};

export const Button = React.forwardRef<HTMLButtonElement, ButtonProps>(
  ({ className, variant = "primary", size = "md", loading, disabled, children, type = "button", ...props }, ref) => (
    <button
      ref={ref}
      type={type}
      disabled={disabled || loading}
      className={cn(
        "inline-flex items-center justify-center font-medium whitespace-nowrap transition-all duration-150 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed disabled:pointer-events-none select-none",
        variantClasses[variant],
        sizeClasses[size],
        className
      )}
      {...props}
    >
      {loading && <Loader2 className="h-3.5 w-3.5 animate-spin shrink-0" aria-hidden="true" />}
      {children}
    </button>
  )
);
Button.displayName = "Button";
