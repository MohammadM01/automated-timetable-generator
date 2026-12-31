import { useEffect, useState } from "react";
import { Loader2 } from "lucide-react";
import { BrandLogo } from "./BrandLogo";

/**
 * Progressive, calm loading screen for session verification and serverless cold starts.
 * Shows honest time-elapsed messages with zero fake progress percentages.
 */
export function SessionLoadingScreen({ messageOverride }: { messageOverride?: string }) {
  const [elapsedSec, setElapsedSec] = useState(0);

  useEffect(() => {
    const start = Date.now();
    const timer = window.setInterval(() => {
      setElapsedSec(Math.floor((Date.now() - start) / 1000));
    }, 1000);
    return () => window.clearInterval(timer);
  }, []);

  const message =
    messageOverride ??
    (elapsedSec < 3
      ? "Loading your workspace…"
      : elapsedSec < 10
        ? "Connecting to your school…"
        : "Starting the scheduling service. This may take a moment.");

  return (
    <div
      role="status"
      aria-live="polite"
      className="flex min-h-screen flex-col items-center justify-center gap-4 bg-[var(--ism-bg)] px-4 text-center"
    >
      <BrandLogo />
      <div className="flex items-center gap-2.5 text-[14px] text-[var(--ism-text-secondary)]">
        <Loader2 className="h-4 w-4 animate-spin text-[var(--ism-primary)]" aria-hidden="true" />
        <span>{message}</span>
      </div>
    </div>
  );
}
