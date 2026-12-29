import React, { useState } from "react";
import { Eye, EyeOff } from "lucide-react";
import { cn } from "../../lib/utilities/cn";

export interface InputProps extends React.InputHTMLAttributes<HTMLInputElement> {
  hasError?: boolean;
}

export const Input = React.forwardRef<HTMLInputElement, InputProps>(
  ({ className, hasError, ...props }, ref) => (
    <input
      ref={ref}
      className={cn(
        "h-9.5 w-full rounded-lg border bg-[var(--ism-surface)] px-3 text-[13.5px] text-[var(--ism-text)] placeholder:text-[var(--ism-text-muted)] transition-colors duration-150 shadow-[var(--ism-shadow-xs)]",
        hasError
          ? "border-[var(--ism-danger)] focus-visible:outline-[var(--ism-danger)]"
          : "border-[var(--ism-border)] hover:border-[var(--ism-border-strong)] focus-visible:border-[var(--ism-primary)]",
        "disabled:cursor-not-allowed disabled:opacity-60",
        className
      )}
      {...props}
    />
  )
);
Input.displayName = "Input";

export const PasswordInput = React.forwardRef<HTMLInputElement, InputProps>(
  ({ className, hasError, ...props }, ref) => {
    const [visible, setVisible] = useState(false);
    return (
      <div className="relative">
        <Input
          ref={ref}
          type={visible ? "text" : "password"}
          hasError={hasError}
          className={cn("pr-10", className)}
          {...props}
        />
        <button
          type="button"
          onClick={() => setVisible((v) => !v)}
          aria-label={visible ? "Hide password" : "Show password"}
          className="absolute right-2 top-1/2 -translate-y-1/2 inline-flex h-6.5 w-6.5 items-center justify-center rounded-md text-[var(--ism-text-muted)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)] cursor-pointer transition-colors"
        >
          {visible ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
        </button>
      </div>
    );
  }
);
PasswordInput.displayName = "PasswordInput";

export function Field({
  label,
  htmlFor,
  error,
  hint,
  required,
  children,
}: {
  label: string;
  htmlFor: string;
  error?: string;
  hint?: string;
  required?: boolean;
  children: React.ReactNode;
}) {
  return (
    <div className="space-y-1.5">
      <label
        htmlFor={htmlFor}
        className="block text-[12.5px] font-medium text-[var(--ism-text)]"
      >
        {label}
        {required && <span className="ml-0.5 text-[var(--ism-danger)]">*</span>}
      </label>
      {children}
      {error ? (
        <p role="alert" className="text-[12px] text-[var(--ism-danger)] leading-snug">
          {error}
        </p>
      ) : hint ? (
        <p className="text-[12px] text-[var(--ism-text-secondary)] leading-snug">
          {hint}
        </p>
      ) : null}
    </div>
  );
}
