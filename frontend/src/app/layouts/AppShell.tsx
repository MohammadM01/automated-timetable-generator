import React, { useEffect, useMemo, useRef, useState } from "react";
import { Link, NavLink, Outlet, useLocation } from "react-router-dom";
import { AnimatePresence, motion } from "motion/react";
import {
  BookOpen,
  Building2,
  CalendarDays,
  CalendarRange,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  FileSpreadsheet,
  GraduationCap,
  LayoutDashboard,
  Link2,
  LockKeyhole,
  LogOut,
  Menu,
  School,
  Search,
  SlidersHorizontal,
  Sparkles,
  Upload,
  UserCheck,
  Users,
  X,
} from "lucide-react";
import { BrandLogo } from "../../components/shared/BrandLogo";
import { CommandPalette, type CommandItem } from "../../components/shared/CommandPalette";
import { ThemeToggle } from "../../components/shared/ThemeToggle";
import { cn, safeInitials } from "../../lib/utilities/cn";
import { useAuth } from "../../features/auth/AuthProvider";
import type { AcademicYearResponse } from "../../types/api";

interface NavItem {
  label: string;
  to: string;
  icon: React.ComponentType<{ className?: string }>;
  keywords?: string;
}

const NAV_GROUPS: Array<{ title: string; items: NavItem[] }> = [
  {
    title: "Overview",
    items: [{ label: "Dashboard", to: "/app/dashboard", icon: LayoutDashboard, keywords: "home overview status" }],
  },
  {
    title: "School setup",
    items: [
      { label: "School settings", to: "/app/school-settings", icon: School, keywords: "profile academic year" },
      { label: "Calendar", to: "/app/calendar", icon: CalendarRange, keywords: "periods days recess breaks friday" },
      { label: "Teachers", to: "/app/teachers", icon: Users, keywords: "faculty principal workload availability" },
      { label: "Classes", to: "/app/classes", icon: GraduationCap, keywords: "standards divisions sections" },
      { label: "Subjects", to: "/app/subjects", icon: BookOpen, keywords: "catalogue colors codes" },
      { label: "Curriculum", to: "/app/curriculum", icon: CalendarDays, keywords: "weekly periods doubles requirements" },
      { label: "Rooms & facilities", to: "/app/rooms", icon: Building2, keywords: "classroom lab auditorium sports library capacity" },
      { label: "Import data", to: "/app/import", icon: Upload, keywords: "excel xlsx upload onboard template" },
    ],
  },
  {
    title: "Scheduling",
    items: [
      { label: "Assignments", to: "/app/assignments", icon: Link2, keywords: "teacher subject class allocation" },
      { label: "Rules & prefs", to: "/app/rules", icon: SlidersHorizontal, keywords: "weights soft constraints" },
      { label: "Locked lessons", to: "/app/locked-lessons", icon: LockKeyhole, keywords: "pinned fixed slots" },
      { label: "Generate", to: "/app/generate", icon: Sparkles, keywords: "create build balance optimize alternatives" },
      { label: "My timetables", to: "/app/timetables", icon: CalendarDays, keywords: "drafts versions history compare" },
      { label: "Published", to: "/app/timetables/published", icon: CalendarRange, keywords: "official active school timetable" },
      { label: "Substitutions", to: "/app/substitutions", icon: UserCheck, keywords: "absent teacher cover substitute leave" },
    ],
  },
  {
    title: "Reporting",
    items: [{ label: "Reports & exports", to: "/app/reports", icon: FileSpreadsheet, keywords: "excel xlsx pdf print workload" }],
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
  const location = useLocation();
  const [collapsed, setCollapsed] = useState<boolean>(() => {
    try {
      return localStorage.getItem(SIDEBAR_KEY) === "true";
    } catch {
      return false;
    }
  });
  const [mobileOpen, setMobileOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [accountOpen, setAccountOpen] = useState(false);
  const accountRef = useRef<HTMLDivElement>(null);
  const [years, setYears] = useState<AcademicYearResponse[]>([]);
  const [selectedYearId, setSelectedYearId] = useState<string | null>(null);

  // Global Ctrl+K / Cmd+K Command Palette shortcut
  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setPaletteOpen((v) => !v);
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  // Close account menu on outside click or Escape
  useEffect(() => {
    if (!accountOpen) return;
    function onDown(e: MouseEvent) {
      if (accountRef.current && !accountRef.current.contains(e.target as Node)) setAccountOpen(false);
    }
    function onKey(e: KeyboardEvent) {
      if (e.key === "Escape") setAccountOpen(false);
    }
    document.addEventListener("mousedown", onDown);
    window.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onDown);
      window.removeEventListener("keydown", onKey);
    };
  }, [accountOpen]);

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

  const commandItems = useMemo<CommandItem[]>(() => {
    const out: CommandItem[] = [];
    for (const g of NAV_GROUPS) {
      for (const it of g.items) {
        out.push({ id: it.to, label: it.label, group: g.title, to: it.to, keywords: it.keywords });
      }
    }
    out.push({ id: "/app/teachers/principal", label: "Principal teaching profile", group: "School setup", to: "/app/teachers/principal", keywords: "principal workload" });
    out.push({ id: "/app/teachers/new", label: "Add new teacher", group: "School setup", to: "/app/teachers/new", keywords: "create faculty" });
    out.push({ id: "/demo", label: "Open interactive demo", group: "Tools", to: "/demo", keywords: "preview sample" });
    return out;
  }, []);

  const breadcrumb = useMemo(() => {
    for (const g of NAV_GROUPS) {
      for (const it of g.items) {
        if (location.pathname === it.to || (it.to !== "/app/timetables" && location.pathname.startsWith(it.to + "/"))) {
          return { group: g.title, label: it.label };
        }
      }
    }
    if (location.pathname.startsWith("/app/timetables/")) return { group: "Scheduling", label: "Timetable editor" };
    if (location.pathname.startsWith("/app/generate/jobs/")) return { group: "Scheduling", label: "Generation job" };
    return { group: "Workspace", label: "Overview" };
  }, [location.pathname]);

  const sidebarContent = (isMobile = false) => (
    <div className="flex h-full flex-col bg-[var(--ism-sidebar)]">
      <div className={cn("flex h-14 items-center border-b border-[var(--ism-border)] px-3.5", collapsed && !isMobile ? "justify-center px-2" : "justify-between")}>
        <Link to="/app/dashboard" onClick={() => setMobileOpen(false)} className="shrink-0">
          <BrandLogo compact={collapsed && !isMobile} />
        </Link>
        {isMobile ? (
          <button
            type="button"
            aria-label="Close navigation"
            onClick={() => setMobileOpen(false)}
            className="inline-flex h-8 w-8 items-center justify-center rounded-md text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] cursor-pointer"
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

      {/* Quick command search trigger inside expanded sidebar */}
      {(!collapsed || isMobile) && (
        <div className="px-3 pt-3">
          <button
            type="button"
            onClick={() => {
              setMobileOpen(false);
              setPaletteOpen(true);
            }}
            className="flex h-8.5 w-full items-center justify-between rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[12.5px] text-[var(--ism-text-muted)] hover:border-[var(--ism-border-strong)] hover:text-[var(--ism-text-secondary)] transition-colors cursor-pointer"
          >
            <span className="inline-flex items-center gap-2">
              <Search className="h-3.5 w-3.5" />
              Jump to…
            </span>
            <kbd className="rounded border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] px-1.5 py-0.5 text-[10px] font-medium">
              Ctrl K
            </kbd>
          </button>
        </div>
      )}

      <nav aria-label="Workspace navigation" className="flex-1 overflow-y-auto px-2.5 py-3 space-y-4">
        {NAV_GROUPS.map((group) => (
          <div key={group.title}>
            {(!collapsed || isMobile) && (
              <p className="mb-1 px-2.5 text-[10.5px] font-semibold uppercase tracking-[0.06em] text-[var(--ism-text-muted)]">
                {group.title}
              </p>
            )}
            <ul className="space-y-0.5">
              {group.items.map((item) => {
                const Icon = item.icon;
                return (
                  <li key={item.to}>
                    <NavLink
                      to={item.to}
                      end={item.to === "/app/timetables"}
                      onClick={() => setMobileOpen(false)}
                      title={collapsed && !isMobile ? item.label : undefined}
                      className={({ isActive }) =>
                        cn(
                          "relative flex items-center gap-2.5 rounded-md px-2.5 py-1.5 text-[13px] font-medium transition-colors duration-150",
                          collapsed && !isMobile && "justify-center px-2",
                          isActive
                            ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)] before:absolute before:left-0 before:top-1.5 before:bottom-1.5 before:w-[2.5px] before:rounded-full before:bg-[var(--ism-primary)]"
                            : "text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                        )
                      }
                    >
                      <Icon className="h-4 w-4 shrink-0" />
                      {(!collapsed || isMobile) && <span className="truncate">{item.label}</span>}
                    </NavLink>
                  </li>
                );
              })}
            </ul>
          </div>
        ))}
      </nav>

      <div className="border-t border-[var(--ism-border)] p-2.5 space-y-1.5">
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
            "flex items-center gap-2 rounded-md px-2.5 py-1.5 text-[12.5px] font-medium text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)] transition-colors",
            collapsed && !isMobile && "justify-center px-0"
          )}
          title="Open interactive demo"
        >
          <CalendarDays className="h-4 w-4 shrink-0 opacity-75" />
          {(!collapsed || isMobile) && <span className="truncate">Interactive demo</span>}
        </Link>
        <button
          type="button"
          onClick={() => void logout()}
          className={cn(
            "flex w-full items-center gap-2 rounded-md px-2.5 py-1.5 text-[12.5px] font-medium text-[var(--ism-text-secondary)] hover:bg-[var(--ism-danger-bg)] hover:text-[var(--ism-danger)] transition-colors cursor-pointer",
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
          "hidden shrink-0 border-r border-[var(--ism-border)] lg:block transition-[width] duration-200 ease-out print:hidden",
          collapsed ? "w-[64px]" : "w-[236px]"
        )}
      >
        <div className="sticky top-0 h-screen">{sidebarContent(false)}</div>
      </aside>

      {/* Mobile Drawer */}
      <AnimatePresence>
        {mobileOpen && (
          <div className="fixed inset-0 z-50 lg:hidden print:hidden">
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              transition={{ duration: 0.16 }}
              onClick={() => setMobileOpen(false)}
              className="absolute inset-0 bg-[#0b1220]/55"
            />
            <motion.aside
              initial={{ x: "-100%" }}
              animate={{ x: 0 }}
              exit={{ x: "-100%" }}
              transition={{ duration: 0.2, ease: [0.22, 1, 0.36, 1] }}
              className="relative z-10 h-full w-[256px] max-w-[82vw] border-r border-[var(--ism-border)] shadow-[var(--ism-shadow-lg)]"
            >
              {sidebarContent(true)}
            </motion.aside>
          </div>
        )}
      </AnimatePresence>

      {/* Main Column */}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-30 flex h-14 items-center justify-between gap-3 border-b border-[var(--ism-border)] bg-[var(--ism-surface)]/95 px-4 backdrop-blur-md sm:px-6 print:hidden">
          <div className="flex min-w-0 items-center gap-3">
            <button
              type="button"
              aria-label="Open navigation menu"
              onClick={() => setMobileOpen(true)}
              className="inline-flex h-8.5 w-8.5 shrink-0 items-center justify-center rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text)] lg:hidden cursor-pointer"
            >
              <Menu className="h-4 w-4" />
            </button>
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-[12.5px] min-w-0">
                <span className="truncate font-semibold text-[var(--ism-text)]">
                  {user?.membership.schoolName ?? "School workspace"}
                </span>
                <span className="hidden text-[var(--ism-text-muted)] sm:inline">/</span>
                <span className="hidden text-[var(--ism-text-muted)] sm:inline">{breadcrumb.group}</span>
                <span className="hidden text-[var(--ism-text-muted)] md:inline">/</span>
                <span className="hidden font-medium text-[var(--ism-text-secondary)] md:inline truncate">
                  {breadcrumb.label}
                </span>
              </div>
            </div>
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => setPaletteOpen(true)}
              aria-label="Open command palette"
              className="hidden h-8 items-center gap-2 rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/60 px-2.5 text-[12px] text-[var(--ism-text-muted)] hover:border-[var(--ism-border-strong)] hover:text-[var(--ism-text)] transition-colors sm:inline-flex cursor-pointer lg:hidden"
            >
              <Search className="h-3.5 w-3.5" />
              <span>Ctrl K</span>
            </button>

            {years.length > 0 && (
              <select
                aria-label="Select academic year"
                value={selectedYearId ?? ""}
                onChange={(e) => setSelectedYearId(e.target.value || null)}
                className="h-8 max-w-[144px] rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12.5px] font-medium text-[var(--ism-text)] hover:border-[var(--ism-border-strong)] cursor-pointer"
              >
                {years.map((y) => (
                  <option key={y.id} value={y.id}>
                    {y.label}
                  </option>
                ))}
              </select>
            )}

            <ThemeToggle />

            {/* Principal Account Menu */}
            <div ref={accountRef} className="relative">
              <button
                type="button"
                aria-expanded={accountOpen}
                aria-label="Account menu"
                onClick={() => setAccountOpen((v) => !v)}
                className="inline-flex h-8 items-center gap-1.5 rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface)] pl-1 pr-2 text-[12px] font-medium text-[var(--ism-text)] hover:border-[var(--ism-border-strong)] transition-colors cursor-pointer"
              >
                <span className="inline-flex h-6 w-6 items-center justify-center rounded bg-[#0b1220] dark:bg-[var(--ism-primary)] text-[10.5px] font-semibold text-white select-none">
                  {safeInitials(user?.fullName)}
                </span>
                <span className="hidden max-w-[110px] truncate md:inline">{user?.fullName ?? "Principal"}</span>
                <ChevronDown className="h-3 w-3 text-[var(--ism-text-muted)]" />
              </button>

              <AnimatePresence>
                {accountOpen && (
                  <motion.div
                    initial={{ opacity: 0, y: 4, scale: 0.98 }}
                    animate={{ opacity: 1, y: 0, scale: 1 }}
                    exit={{ opacity: 0, y: 4, scale: 0.98 }}
                    transition={{ duration: 0.14 }}
                    className="absolute right-0 mt-1.5 w-56 overflow-hidden rounded-lg border border-[var(--ism-border-strong)] bg-[var(--ism-surface-raised)] p-1 shadow-[var(--ism-shadow-md)] z-50"
                  >
                    <div className="border-b border-[var(--ism-border)] px-2.5 py-2">
                      <p className="truncate text-[13px] font-semibold text-[var(--ism-text)]">{user?.fullName ?? "Principal"}</p>
                      <p className="truncate text-[11.5px] text-[var(--ism-text-muted)]">{user?.email ?? ""}</p>
                    </div>
                    <Link
                      to="/app/teachers/principal"
                      onClick={() => setAccountOpen(false)}
                      className="mt-1 flex items-center rounded-md px-2.5 py-1.5 text-[12.5px] text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                    >
                      Principal teaching profile
                    </Link>
                    <Link
                      to="/app/school-settings"
                      onClick={() => setAccountOpen(false)}
                      className="flex items-center rounded-md px-2.5 py-1.5 text-[12.5px] text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                    >
                      School settings
                    </Link>
                    <button
                      type="button"
                      onClick={() => {
                        setAccountOpen(false);
                        void logout();
                      }}
                      className="mt-1 flex w-full items-center gap-2 rounded-md border-t border-[var(--ism-border)] px-2.5 py-1.5 pt-2 text-[12.5px] font-medium text-[var(--ism-danger)] hover:bg-[var(--ism-danger-bg)] cursor-pointer"
                    >
                      <LogOut className="h-3.5 w-3.5" /> Sign out
                    </button>
                  </motion.div>
                )}
              </AnimatePresence>
            </div>
          </div>
        </header>

        <main className="mx-auto w-full max-w-[1440px] flex-1 px-4 py-5 sm:px-6 sm:py-6">
          <motion.div
            key={location.pathname}
            initial={{ opacity: 0.92, y: 4 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.16, ease: [0.22, 1, 0.36, 1] }}
          >
            <Outlet context={{ selectedYearId, setSelectedYearId, years, setYears } satisfies AppShellContext} />
          </motion.div>
        </main>
      </div>

      <CommandPalette
        open={paletteOpen}
        onClose={() => setPaletteOpen(false)}
        items={commandItems}
        onLogout={() => void logout()}
      />
    </div>
  );
}
