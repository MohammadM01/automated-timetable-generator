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
    "bg-[var(--ism-primary)] text-[var(--ism-primary-ink)] border border-transparent hover:bg-[var(--ism-primary-hover)] shadow-[var(--ism-shadow-xs)] active:scale-[0.98]",
  secondary:
    "bg-[var(--ism-surface-muted)] text-[var(--ism-text)] border border-[var(--ism-border)] hover:border-[var(--ism-border-strong)] hover:bg-[var(--ism-border)]/45 active:scale-[0.98]",
  outline:
    "bg-[var(--ism-surface)] text-[var(--ism-text)] border border-[var(--ism-border)] hover:border-[var(--ism-border-strong)] hover:bg-[var(--ism-surface-muted)] shadow-[var(--ism-shadow-xs)] active:scale-[0.98]",
  ghost:
    "bg-transparent text-[var(--ism-text-secondary)] border border-transparent hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]",
  danger:
    "bg-[var(--ism-danger)] text-white border border-transparent hover:opacity-90 active:scale-[0.98]",
};

const sizeClasses: Record<NonNullable<ButtonProps["size"]>, string> = {
  sm: "h-8 px-3 text-[13px] rounded-lg gap-1.5",
  md: "h-9.5 px-4 text-[13.5px] rounded-lg gap-2",
  lg: "h-11 px-5 text-[14.5px] rounded-[10px] gap-2",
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
      {loading && <Loader2 className="h-4 w-4 animate-spin shrink-0" aria-hidden="true" />}
      {children}
    </button>
  )
);
Button.displayName = "Button";
