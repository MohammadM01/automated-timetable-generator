import React, { useState } from "react";
import { Link, NavLink, Outlet } from "react-router-dom";
import { AnimatePresence, motion } from "motion/react";
import {
  BookOpen,
  CalendarDays,
  CalendarRange,
  ChevronLeft,
  ChevronRight,
  GraduationCap,
  LayoutDashboard,
  Link2,
  LockKeyhole,
  LogOut,
  Menu,
  School,
  Settings,
  SlidersHorizontal,
  Sparkles,
  Users,
  X,
  FileSpreadsheet,
} from "lucide-react";
import { BrandLogo } from "../../components/shared/BrandLogo";
import { ThemeToggle } from "../../components/shared/ThemeToggle";
import { Badge } from "../../components/ui/Card";
import { cn, safeInitials } from "../../lib/utilities/cn";
import { useAuth } from "../../features/auth/AuthProvider";
import type { AcademicYearResponse } from "../../types/api";

interface NavItem {
  label: string;
  to?: string;
  icon: React.ComponentType<{ className?: string }>;
  upcoming?: boolean;
}

const NAV_GROUPS: Array<{ title: string; items: NavItem[] }> = [
  {
    title: "Overview",
    items: [{ label: "Dashboard", to: "/app/dashboard", icon: LayoutDashboard }],
  },
  {
    title: "School setup",
    items: [
      { label: "School settings", to: "/app/school-settings", icon: School },
      { label: "Calendar", to: "/app/calendar", icon: CalendarRange },
      { label: "Teachers", to: "/app/teachers", icon: Users },
      { label: "Classes", to: "/app/classes", icon: GraduationCap },
      { label: "Subjects", to: "/app/subjects", icon: BookOpen },
      { label: "Curriculum", to: "/app/curriculum", icon: CalendarDays },
    ],
  },
  {
    title: "Scheduling",
    items: [
      { label: "Assignments", to: "/app/assignments", icon: Link2 },
      { label: "Rules & prefs", to: "/app/rules", icon: SlidersHorizontal },
      { label: "Locked lessons", to: "/app/locked-lessons", icon: LockKeyhole },
      { label: "Generate", to: "/app/generate", icon: Sparkles },
      { label: "My timetables", to: "/app/timetables", icon: CalendarDays },
      { label: "Published", to: "/app/timetables/published", icon: CalendarRange },
    ],
  },
  {
    title: "Management",
    items: [
      { label: "Reports", to: "/app/reports", icon: FileSpreadsheet },
      { label: "Settings", icon: Settings, upcoming: true },
    ],
  },
];

export interface AppShellContext {
  selectedYearId: string | null;
  setSelectedYearId: (id: string | null) => void;
  years: AcademicYearResponse[];
  setYears: (years: AcademicYearResponse[]) => void;
}

const SIDEBAR_KEY = "ism-sidebar-collapsed";

export function AppShell() {
  const { user, logout } = useAuth();
  const [collapsed, setCollapsed] = useState<boolean>(() => {
    try {
      return localStorage.getItem(SIDEBAR_KEY) === "true";
    } catch {
      return false;
    }
  });
  const [mobileOpen, setMobileOpen] = useState(false);
  const [years, setYears] = useState<AcademicYearResponse[]>([]);
  const [selectedYearId, setSelectedYearId] = useState<string | null>(null);

  function toggleCollapsed() {
    setCollapsed((prev) => {
      const next = !prev;
      try {
        localStorage.setItem(SIDEBAR_KEY, String(next));
      } catch {
        // ignore storage errors
      }
      return next;
    });
  }

  const sidebarContent = (isMobile = false) => (
    <div className="flex h-full flex-col bg-[var(--ism-sidebar)]">
      <div className={cn("flex h-16 items-center border-b border-[var(--ism-border)] px-4", collapsed && !isMobile ? "justify-center px-2" : "justify-between")}>
        <Link to="/app/dashboard" onClick={() => setMobileOpen(false)}>
          <BrandLogo compact={collapsed && !isMobile} />
        </Link>
        {isMobile ? (
          <button
            type="button"
            aria-label="Close navigation"
            onClick={() => setMobileOpen(false)}
            className="inline-flex h-8 w-8 items-center justify-center rounded-lg text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] cursor-pointer"
          >
            <X className="h-4 w-4" />
          </button>
        ) : (
          !collapsed && (
            <button
              type="button"
              onClick={toggleCollapsed}
              aria-label="Collapse sidebar"
              title="Collapse sidebar"
              className="inline-flex h-7 w-7 items-center justify-center rounded-md text-[var(--ism-text-muted)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)] cursor-pointer transition-colors"
            >
              <ChevronLeft className="h-4 w-4" />
            </button>
          )
        )}
      </div>

      <nav aria-label="Workspace navigation" className="flex-1 overflow-y-auto px-3 py-4 space-y-5">
        {NAV_GROUPS.map((group) => (
          <div key={group.title}>
            {(!collapsed || isMobile) && (
              <p className="mb-1.5 px-2.5 text-[11px] font-semibold uppercase tracking-[0.06em] text-[var(--ism-text-muted)]">
                {group.title}
              </p>
            )}
            <ul className="space-y-0.5">
              {group.items.map((item) => {
                const Icon = item.icon;
                if (item.to) {
                  return (
                    <li key={item.label}>
                      <NavLink
                        to={item.to}
                        onClick={() => setMobileOpen(false)}
                        title={collapsed && !isMobile ? item.label : undefined}
                        className={({ isActive }) =>
                          cn(
                            "flex items-center gap-2.5 rounded-lg px-2.5 py-2 text-[13.5px] font-medium transition-colors",
                            collapsed && !isMobile && "justify-center px-2",
                            isActive
                              ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                              : "text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                          )
                        }
                      >
                        <Icon className="h-4 w-4 shrink-0" />
                        {(!collapsed || isMobile) && <span className="truncate">{item.label}</span>}
                      </NavLink>
                    </li>
                  );
                }
                return (
                  <li key={item.label}>
                    <div
                      aria-disabled="true"
                      title={`${item.label} — upcoming phase`}
                      className={cn(
                        "flex items-center justify-between gap-2 rounded-lg px-2.5 py-1.5 text-[13px] text-[var(--ism-text-muted)] cursor-default select-none",
                        collapsed && !isMobile && "justify-center px-2"
                      )}
                    >
                      <span className="inline-flex items-center gap-2.5 min-w-0">
                        <Icon className="h-4 w-4 shrink-0 opacity-70" />
                        {(!collapsed || isMobile) && <span className="truncate">{item.label}</span>}
                      </span>
                      {(!collapsed || isMobile) && (
                        <span className="rounded bg-[var(--ism-surface-muted)] px-1.5 py-0.5 text-[10px] font-medium uppercase tracking-[0.03em] text-[var(--ism-text-muted)]">
                          Soon
                        </span>
                      )}
                    </div>
                  </li>
                );
              })}
            </ul>
          </div>
        ))}
      </nav>

      <div className="border-t border-[var(--ism-border)] p-3 space-y-2">
        {collapsed && !isMobile && (
          <button
            type="button"
            onClick={toggleCollapsed}
            aria-label="Expand sidebar"
            title="Expand sidebar"
            className="mx-auto flex h-8 w-8 items-center justify-center rounded-md text-[var(--ism-text-muted)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)] cursor-pointer transition-colors"
          >
            <ChevronRight className="h-4 w-4" />
          </button>
        )}
        <Link
          to="/demo"
          className={cn(
            "flex items-center gap-2 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 py-2 text-[12.5px] font-medium text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)] hover:border-[var(--ism-border-strong)] transition-colors",
            collapsed && !isMobile && "justify-center px-0"
          )}
          title="Open synthetic demo"
        >
          <CalendarDays className="h-4 w-4 shrink-0" />
          {(!collapsed || isMobile) && <span className="truncate">Open demo preview</span>}
        </Link>
        <button
          type="button"
          onClick={() => void logout()}
          className={cn(
            "flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-[13px] font-medium text-[var(--ism-text-secondary)] hover:bg-[var(--ism-danger-bg)] hover:text-[var(--ism-danger)] transition-colors cursor-pointer",
            collapsed && !isMobile && "justify-center px-0"
          )}
          title="Sign out"
        >
          <LogOut className="h-4 w-4 shrink-0" />
          {(!collapsed || isMobile) && <span>Sign out</span>}
        </button>
      </div>
    </div>
  );

  return (
    <div className="flex min-h-screen bg-[var(--ism-bg)] text-[var(--ism-text)]">
      {/* Desktop Sidebar */}
      <aside
        className={cn(
          "hidden shrink-0 border-r border-[var(--ism-border)] lg:block transition-[width] duration-200 ease-out",
          collapsed ? "w-[68px]" : "w-[244px]"
        )}
      >
        <div className="sticky top-0 h-screen">{sidebarContent(false)}</div>
      </aside>

      {/* Mobile Drawer */}
      <AnimatePresence>
        {mobileOpen && (
          <div className="fixed inset-0 z-50 lg:hidden">
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={() => setMobileOpen(false)}
              className="absolute inset-0 bg-[#0b1020]/55"
            />
            <motion.aside
              initial={{ x: "-100%" }}
              animate={{ x: 0 }}
              exit={{ x: "-100%" }}
              transition={{ duration: 0.22, ease: [0.22, 1, 0.36, 1] }}
              className="relative z-10 h-full w-[264px] max-w-[82vw] border-r border-[var(--ism-border)] shadow-[var(--ism-shadow-lg)]"
            >
              {sidebarContent(true)}
            </motion.aside>
          </div>
        )}
      </AnimatePresence>

      {/* Main Column */}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-30 flex h-16 items-center justify-between gap-3 border-b border-[var(--ism-border)] bg-[var(--ism-surface)]/92 px-4 backdrop-blur-md sm:px-6">
          <div className="flex min-w-0 items-center gap-3">
            <button
              type="button"
              aria-label="Open navigation menu"
              onClick={() => setMobileOpen(true)}
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text)] lg:hidden cursor-pointer"
            >
              <Menu className="h-4 w-4" />
            </button>
            <div className="min-w-0">
              <p className="truncate text-[14.5px] font-semibold tracking-[-0.015em] text-[var(--ism-text)]">
                {user?.membership.schoolName ?? "School workspace"}
              </p>
              <p className="hidden text-[11.5px] text-[var(--ism-text-muted)] sm:block">
                Principal workspace
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2.5">
            {years.length > 0 && (
              <select
                aria-label="Select academic year"
                value={selectedYearId ?? ""}
                onChange={(e) => setSelectedYearId(e.target.value || null)}
                className="h-9 max-w-[150px] rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px] font-medium text-[var(--ism-text)] hover:border-[var(--ism-border-strong)] cursor-pointer"
              >
                {years.map((y) => (
                  <option key={y.id} value={y.id}>
                    {y.label}
                  </option>
                ))}
              </select>
            )}
            <Badge tone="neutral" className="hidden md:inline-flex">
              Principal
            </Badge>
            <ThemeToggle />
            <div
              title={user?.fullName ?? "Principal"}
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-[var(--ism-text)] text-[12px] font-semibold text-[var(--ism-surface)] select-none"
            >
              {safeInitials(user?.fullName)}
            </div>
          </div>
        </header>

        <main className="mx-auto w-full max-w-[1380px] flex-1 px-4 py-6 sm:px-6 sm:py-8">
          <Outlet context={{ selectedYearId, setSelectedYearId, years, setYears } satisfies AppShellContext} />
        </main>
      </div>
    </div>
  );
}
