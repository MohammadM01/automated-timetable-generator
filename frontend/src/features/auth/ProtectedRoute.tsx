import React from "react";
import { Navigate, useLocation } from "react-router-dom";
import { AlertCircle, RefreshCw } from "lucide-react";
import { useAuth } from "./AuthProvider";
import { BrandLogo } from "../../components/shared/BrandLogo";
import { Button } from "../../components/ui/Button";

export function ProtectedRoute({ children }: { children: React.ReactNode }) {
  const { user, authStatus, authError, refreshSession } = useAuth();
  const location = useLocation();

  if (authStatus === "loading") {
    return (
      <div className="flex min-h-screen flex-col items-center justify-center gap-4 bg-[var(--ism-bg)] px-4">
        <BrandLogo />
        <p className="text-[14px] text-[var(--ism-text-secondary)]">Checking your session…</p>
      </div>
    );
  }

  if (authStatus === "error") {
    return (
      <div className="flex min-h-screen flex-col items-center justify-center gap-5 bg-[var(--ism-bg)] px-4 text-center">
        <BrandLogo />
        <div className="w-full max-w-md rounded-xl border border-[var(--ism-border)] bg-[var(--ism-surface)] p-6 shadow-[var(--ism-shadow-sm)]">
          <div className="mx-auto mb-3 inline-flex h-10 w-10 items-center justify-center rounded-full bg-[var(--ism-warning-bg)] text-[var(--ism-warning)]">
            <AlertCircle className="h-5 w-5" />
          </div>
          <h1 className="text-[18px] font-semibold text-[var(--ism-text)]">
            Unable to connect right now
          </h1>
          <p className="mt-2 text-[14px] leading-relaxed text-[var(--ism-text-secondary)]">
            {authError ?? "The server may still be waking up. Your session has not been cleared."}
          </p>
          <div className="mt-5 flex justify-center gap-2.5">
            <Button variant="primary" onClick={() => void refreshSession()}>
              <RefreshCw className="h-4 w-4" /> Try again
            </Button>
          </div>
        </div>
      </div>
    );
  }

  if (!user || authStatus === "unauthenticated") {
    const from = location.pathname + location.search;
    return <Navigate to="/login" state={{ from }} replace />;
  }

  return <>{children}</>;
}
