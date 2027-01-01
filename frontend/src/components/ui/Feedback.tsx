import React from "react";
import { AlertCircle, CheckCircle2, Info, X } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { createContext, useCallback, useContext, useState } from "react";
import { Button } from "./Button";

type ToastTone = "info" | "success" | "danger";
interface ToastItem {
  id: number;
  title: string;
  description?: string;
  tone: ToastTone;
}

interface ToastContextValue {
  notify: (toast: Omit<ToastItem, "id">) => void;
}

const ToastContext = createContext<ToastContextValue | null>(null);

export function ToastProvider({ children }: { children: React.ReactNode }) {
  const [items, setItems] = useState<ToastItem[]>([]);

  const dismiss = useCallback((id: number) => {
    setItems((prev) => prev.filter((x) => x.id !== id));
  }, []);

  const notify = useCallback((toast: Omit<ToastItem, "id">) => {
    const id = Date.now() + Math.floor(Math.random() * 1000);
    setItems((prev) => [...prev.slice(-1), { ...toast, id }]);
    window.setTimeout(() => dismiss(id), 2600);
  }, [dismiss]);

  return (
    <ToastContext.Provider value={{ notify }}>
      {children}
      <div
        aria-live="polite"
        className="pointer-events-none fixed bottom-3 right-3 left-3 z-[60] flex flex-col items-center gap-2 md:top-2 md:bottom-auto md:left-1/2 md:right-auto md:w-[min(340px,38vw)] md:-translate-x-1/2"
      >
        <AnimatePresence>
          {items.map((t) => (
            <motion.div
              key={t.id}
              initial={{ opacity: 0, y: -6, scale: 0.98 }}
              animate={{ opacity: 1, y: 0, scale: 1 }}
              exit={{ opacity: 0, y: -4, scale: 0.98 }}
              transition={{ duration: 0.16 }}
              className="pointer-events-auto flex w-full items-center gap-2 rounded-lg border border-[var(--ism-border-strong)] bg-[var(--ism-surface-raised)] px-3 py-2 shadow-[var(--ism-shadow-md)]"
            >
              {t.tone === "success" ? (
                <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-success)]" />
              ) : t.tone === "danger" ? (
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
              ) : (
                <Info className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-info)]" />
              )}
              <div className="min-w-0 flex-1">
                <p className="text-[13.5px] font-medium text-[var(--ism-text)]">{t.title}</p>
                {t.description && (
                  <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">{t.description}</p>
                )}
              </div>
              <button
                type="button"
                aria-label="Dismiss notification"
                onClick={() => dismiss(t.id)}
                className="text-[var(--ism-text-muted)] hover:text-[var(--ism-text)] cursor-pointer"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </motion.div>
          ))}
        </AnimatePresence>
      </div>
    </ToastContext.Provider>
  );
}

export function useToast() {
  const ctx = useContext(ToastContext);
  if (!ctx) throw new Error("useToast must be used inside ToastProvider");
  return ctx;
}

export function ErrorPanel({
  title = "Something went wrong",
  message,
  correlationId,
  onRetry,
}: {
  title?: string;
  message: string;
  correlationId?: string | null;
  onRetry?: () => void;
}) {
  return (
    <div
      role="alert"
      className="rounded-xl border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-5"
    >
      <div className="flex items-start gap-3">
        <AlertCircle className="mt-0.5 h-5 w-5 shrink-0 text-[var(--ism-danger)]" />
        <div className="min-w-0 flex-1">
          <h3 className="text-[14.5px] font-semibold text-[var(--ism-text)]">{title}</h3>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)] leading-relaxed">{message}</p>
          {correlationId && (
            <details className="mt-2">
              <summary className="cursor-pointer text-[12px] text-[var(--ism-text-muted)] hover:text-[var(--ism-text-secondary)]">
                Technical details
              </summary>
              <p className="mt-1 text-[12px] text-[var(--ism-text-muted)] font-mono">
                Reference ID: {correlationId}
              </p>
            </details>
          )}
          {onRetry && (
            <Button variant="outline" size="sm" onClick={onRetry} className="mt-3">
              Try again
            </Button>
          )}
        </div>
      </div>
    </div>
  );
}

export function EmptyState({
  icon,
  title,
  description,
  action,
}: {
  icon: React.ReactNode;
  title: string;
  description: string;
  action?: React.ReactNode;
}) {
  return (
    <div className="flex flex-col items-center justify-center rounded-xl border border-dashed border-[var(--ism-border-strong)] bg-[var(--ism-surface)] px-6 py-10 text-center">
      <div className="mb-3 inline-flex h-11 w-11 items-center justify-center rounded-xl bg-[var(--ism-surface-muted)] text-[var(--ism-text-secondary)]">
        {icon}
      </div>
      <h3 className="text-[15px] font-semibold text-[var(--ism-text)]">{title}</h3>
      <p className="mt-1 max-w-md text-[13.5px] text-[var(--ism-text-secondary)] leading-relaxed">
        {description}
      </p>
      {action && <div className="mt-4">{action}</div>}
    </div>
  );
}
