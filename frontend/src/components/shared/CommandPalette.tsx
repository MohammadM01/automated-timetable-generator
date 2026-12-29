import { useEffect, useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { AnimatePresence, motion } from "motion/react";
import { ArrowRight, LogOut, Moon, Search, Sun } from "lucide-react";
import { cn } from "../../lib/utilities/cn";
import { useTheme } from "../../app/providers/ThemeProvider";

export interface CommandItem {
  id: string;
  label: string;
  group: string;
  to?: string;
  keywords?: string;
  action?: () => void;
}

export function CommandPalette({
  open,
  onClose,
  items,
  onLogout,
}: {
  open: boolean;
  onClose: () => void;
  items: CommandItem[];
  onLogout: () => void;
}) {
  const navigate = useNavigate();
  const { theme: resolvedTheme, toggleTheme } = useTheme();
  const [query, setQuery] = useState("");
  const [activeIdx, setActiveIdx] = useState(0);
  const inputRef = useRef<HTMLInputElement>(null);

  const allItems = useMemo<CommandItem[]>(
    () => [
      ...items,
      {
        id: "cmd-theme",
        label: `Switch to ${resolvedTheme === "dark" ? "light" : "dark"} theme`,
        group: "Preferences",
        keywords: "theme dark light mode appearance",
        action: toggleTheme,
      },
      {
        id: "cmd-logout",
        label: "Sign out",
        group: "Account",
        keywords: "logout exit sign out",
        action: onLogout,
      },
    ],
    [items, resolvedTheme, toggleTheme, onLogout]
  );

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return allItems;
    return allItems.filter(
      (it) =>
        it.label.toLowerCase().includes(q) ||
        it.group.toLowerCase().includes(q) ||
        (it.keywords ?? "").toLowerCase().includes(q)
    );
  }, [allItems, query]);

  useEffect(() => {
    if (!open) return;
    setQuery("");
    setActiveIdx(0);
    const id = window.setTimeout(() => inputRef.current?.focus(), 20);
    return () => window.clearTimeout(id);
  }, [open]);

  useEffect(() => {
    setActiveIdx(0);
  }, [query]);

  function runItem(item: CommandItem) {
    onClose();
    if (item.action) item.action();
    else if (item.to) navigate(item.to);
  }

  return (
    <AnimatePresence>
      {open && (
        <div
          className="fixed inset-0 z-50 flex items-start justify-center px-4 pt-[12vh]"
          role="dialog"
          aria-modal="true"
          aria-label="Command palette"
        >
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.14 }}
            onClick={onClose}
            className="fixed inset-0 bg-[#0b1220]/55 backdrop-blur-[1px]"
          />
          <motion.div
            initial={{ opacity: 0, y: -8, scale: 0.985 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            exit={{ opacity: 0, y: -6, scale: 0.985 }}
            transition={{ duration: 0.16, ease: [0.22, 1, 0.36, 1] }}
            className="relative z-10 w-full max-w-[540px] overflow-hidden rounded-xl border border-[var(--ism-border-strong)] bg-[var(--ism-surface-raised)] shadow-[var(--ism-shadow-lg)]"
          >
            <div className="flex items-center gap-2.5 border-b border-[var(--ism-border)] px-3.5">
              <Search className="h-4 w-4 shrink-0 text-[var(--ism-text-muted)]" />
              <input
                ref={inputRef}
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Escape") {
                    onClose();
                  } else if (e.key === "ArrowDown") {
                    e.preventDefault();
                    setActiveIdx((i) => Math.min(filtered.length - 1, i + 1));
                  } else if (e.key === "ArrowUp") {
                    e.preventDefault();
                    setActiveIdx((i) => Math.max(0, i - 1));
                  } else if (e.key === "Enter" && filtered[activeIdx]) {
                    e.preventDefault();
                    runItem(filtered[activeIdx]);
                  }
                }}
                placeholder="Jump to page or action…"
                className="h-12 flex-1 bg-transparent text-[14px] text-[var(--ism-text)] placeholder:text-[var(--ism-text-muted)] focus:outline-none"
              />
              <kbd className="hidden rounded border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] px-1.5 py-0.5 text-[10.5px] font-medium text-[var(--ism-text-muted)] sm:inline">
                Esc
              </kbd>
            </div>

            <div className="max-h-[340px] overflow-y-auto p-1.5">
              {filtered.length === 0 ? (
                <p className="py-8 text-center text-[13px] text-[var(--ism-text-muted)]">
                  No matching pages or actions.
                </p>
              ) : (
                filtered.map((item, idx) => (
                  <button
                    key={item.id}
                    type="button"
                    onMouseEnter={() => setActiveIdx(idx)}
                    onClick={() => runItem(item)}
                    className={cn(
                      "flex w-full items-center justify-between gap-3 rounded-lg px-3 py-2 text-left text-[13px] cursor-pointer transition-colors",
                      idx === activeIdx
                        ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)] font-medium"
                        : "text-[var(--ism-text)] hover:bg-[var(--ism-surface-muted)]"
                    )}
                  >
                    <span className="flex items-center gap-2.5 min-w-0">
                      {item.id === "cmd-theme" ? (
                        resolvedTheme === "dark" ? <Sun className="h-3.5 w-3.5 shrink-0" /> : <Moon className="h-3.5 w-3.5 shrink-0" />
                      ) : item.id === "cmd-logout" ? (
                        <LogOut className="h-3.5 w-3.5 shrink-0" />
                      ) : (
                        <ArrowRight className="h-3.5 w-3.5 shrink-0 opacity-65" />
                      )}
                      <span className="truncate">{item.label}</span>
                    </span>
                    <span className="shrink-0 text-[11px] text-[var(--ism-text-muted)]">{item.group}</span>
                  </button>
                ))
              )}
            </div>
          </motion.div>
        </div>
      )}
    </AnimatePresence>
  );
}
