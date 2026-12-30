import { Moon, Sun } from "lucide-react";
import { useTheme } from "../../app/providers/ThemeProvider";
import { cn } from "../../lib/utilities/cn";

export function ThemeToggle({ className }: { className?: string }) {
  const { theme, toggleTheme } = useTheme();
  return (
    <button
      type="button"
      onClick={toggleTheme}
      aria-label={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
      title={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
      className={cn(
        "inline-flex h-10 w-10 items-center justify-center rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text-secondary)] transition-colors hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)] cursor-pointer",
        className
      )}
    >
      {theme === "dark" ? <Sun className="h-[18px] w-[18px]" /> : <Moon className="h-[18px] w-[18px]" />}
    </button>
  );
}
