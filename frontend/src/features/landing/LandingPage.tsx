import { useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { AnimatePresence, motion } from "motion/react";
import {
  ArrowRight,
  BarChart3,
  CalendarClock,
  Check,
  CheckCircle2,
  ChevronDown,
  FileSpreadsheet,
  Layers,
  LockKeyhole,
  Menu,
  Play,
  ShieldCheck,
  Sparkles,
  UserCheck,
  Users,
  X,
} from "lucide-react";
import { BrandLogo } from "../../components/shared/BrandLogo";
import { ThemeToggle } from "../../components/shared/ThemeToggle";
import { Badge } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { cn } from "../../lib/utilities/cn";
import { TimetableGrid, type SelectedLessonDetail } from "../timetables/TimetableGrid";
import { LessonDetailsDialog } from "../timetables/TimetableExtras";
import { buildDemoTimetable, DEMO_QUALITY_METRICS } from "../demo/demoAdapter";

const TRUST_POINTS = [
  "Zero teacher or class clashes",
  "5- or 6-day flexible bell schedules",
  "Principal teaching limits built in",
  "Print-ready PDF & Excel packs",
];

const FEATURES = [
  {
    icon: ShieldCheck,
    title: "Zero scheduling conflicts",
    body: "Every generated schedule guarantees no teacher or class is ever double-booked, and every weekly period count is met exactly.",
  },
  {
    icon: Users,
    title: "Smart teacher workloads",
    body: "Set daily limits, weekly caps, consecutive teaching maximums, free-period targets, and personal availability for each teacher.",
  },
  {
    icon: UserCheck,
    title: "Principal teaching profile",
    body: "Principals who also take classes can configure reduced teaching hours alongside administrative responsibilities.",
  },
  {
    icon: CalendarClock,
    title: "Your real bell schedule",
    body: "Support 5- or 6-day weeks, shorter Fridays, custom period lengths, morning assemblies, recess, and lunch breaks.",
  },
  {
    icon: Layers,
    title: "Unbroken lab & double periods",
    body: "Keep science labs, art workshops, and double lessons together in back-to-back periods — never split across recess.",
  },
  {
    icon: Sparkles,
    title: "Balanced school weeks",
    body: "Automatically reduces idle gaps for teachers, spreads subjects evenly across days, and avoids tiring back-to-back repeats.",
  },
  {
    icon: LockKeyhole,
    title: "Pin fixed lessons first",
    body: "Lock assemblies, shared computer labs, or senior teacher slots in place and build the rest of the school schedule cleanly around them.",
  },
  {
    icon: FileSpreadsheet,
    title: "Shareable PDF & Excel exports",
    body: "Export styled Excel workbooks, crisp A4 and A3 landscape PDF packs, and ink-saving printouts for every class and teacher.",
  },
];

const WORKFLOW_STEPS = [
  {
    step: "01",
    title: "Set up your school week",
    desc: "Choose your academic year, working days, custom period timings, breaks, and whether you teach classes as principal.",
  },
  {
    step: "02",
    title: "Add teachers, classes & subjects",
    desc: "Enter weekly periods, mandatory double blocks, teacher availability, and any fixed periods you want locked in place.",
  },
  {
    step: "03",
    title: "Generate, compare & publish",
    desc: "Review multiple conflict-free options side by side, fine-tune with drag-and-drop editing, and publish clean PDF or Excel schedules.",
  },
];

const FAQS = [
  {
    q: "How long does it take to build a complete school timetable?",
    a: "Once your teachers, classes, and weekly periods are entered, iSM Timetables generates a full conflict-free schedule in seconds and continues balancing idle gaps and daily workloads automatically.",
  },
  {
    q: "Can a school principal also teach classes?",
    a: "Yes. You can enable or disable teaching for the principal each academic year and set dedicated daily, weekly, and administrative free-period limits.",
  },
  {
    q: "What if Friday is shorter or we follow a 6-day week?",
    a: "Every weekday has its own period count, timings, assembly, and recess breaks. Short Fridays, half-day Saturdays, and non-standard weekends work seamlessly.",
  },
  {
    q: "Can I make manual changes after the timetable is generated?",
    a: "Yes. Drag and drop or click to move and swap lessons with instant clash checks, smart suggestions, undo/redo history, and versioned publishing.",
  },
  {
    q: "Are the timetables in the demo real school records?",
    a: "No. The interactive demo showcases a sample 44-teacher, 22-class school with 1,096 weekly periods so you can explore freely before creating your own workspace.",
  },
];

export default function LandingPage() {
  const [mobileMenu, setMobileMenu] = useState(false);
  const [previewEntity, setPreviewEntity] = useState<0 | 1 | 2>(0);
  const [previewStage, setPreviewStage] = useState<0 | 1>(1);
  const [previewTab, setPreviewTab] = useState<"schedule" | "balance">("schedule");
  const [selectedLesson, setSelectedLesson] = useState<SelectedLessonDetail | null>(null);
  const [openFaq, setOpenFaq] = useState<number | null>(0);

  const previewModel = useMemo(
    () => buildDemoTimetable(previewEntity, previewStage),
    [previewEntity, previewStage]
  );

  // Show P1–P6 + recess in hero frame so short Friday and double blocks are immediately clear
  const compactHeroModel = useMemo(() => {
    const allowed = new Set(["p1", "p2", "p3", "recess", "p4", "p5", "p6"]);
    return {
      ...previewModel,
      rows: previewModel.rows.filter((r) => allowed.has(r.rowId)),
    };
  }, [previewModel]);

  return (
    <div className="min-h-screen bg-[var(--ism-bg)] text-[var(--ism-text)]">
      {/* Sticky Top Header */}
      <header className="sticky top-0 z-40 border-b border-[var(--ism-border)] bg-[var(--ism-surface)]/92 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-[1280px] items-center justify-between gap-4 px-4 sm:px-6">
          <Link to="/" className="shrink-0">
            <BrandLogo />
          </Link>

          <nav
            aria-label="Primary navigation"
            className="hidden md:flex items-center gap-7 text-[14px] font-medium text-[var(--ism-text-secondary)]"
          >
            <a href="#features" className="hover:text-[var(--ism-text)] transition-colors">
              Features
            </a>
            <a href="#how-it-works" className="hover:text-[var(--ism-text)] transition-colors">
              How it works
            </a>
            <Link to="/demo" className="hover:text-[var(--ism-text)] transition-colors">
              Interactive demo
            </Link>
            <a href="#faq" className="hover:text-[var(--ism-text)] transition-colors">
              FAQ
            </a>
          </nav>

          <div className="hidden md:flex items-center gap-2.5">
            <ThemeToggle />
            <Link to="/login">
              <Button variant="ghost" size="sm">
                Sign in
              </Button>
            </Link>
            <Link to="/register">
              <Button variant="primary" size="sm">
                Create your timetable
              </Button>
            </Link>
          </div>

          <div className="flex items-center gap-2 md:hidden">
            <ThemeToggle />
            <button
              type="button"
              aria-label={mobileMenu ? "Close menu" : "Open menu"}
              onClick={() => setMobileMenu((v) => !v)}
              className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text)] cursor-pointer"
            >
              {mobileMenu ? <X className="h-4 w-4" /> : <Menu className="h-4 w-4" />}
            </button>
          </div>
        </div>

        <AnimatePresence>
          {mobileMenu && (
            <motion.div
              initial={{ opacity: 0, height: 0 }}
              animate={{ opacity: 1, height: "auto" }}
              exit={{ opacity: 0, height: 0 }}
              transition={{ duration: 0.18 }}
              className="overflow-hidden border-t border-[var(--ism-border)] bg-[var(--ism-surface)] md:hidden"
            >
              <div className="flex flex-col gap-1 px-4 py-3 text-[14.5px] font-medium">
                <a
                  href="#features"
                  onClick={() => setMobileMenu(false)}
                  className="rounded-lg px-3 py-2.5 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                >
                  Features
                </a>
                <a
                  href="#how-it-works"
                  onClick={() => setMobileMenu(false)}
                  className="rounded-lg px-3 py-2.5 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                >
                  How it works
                </a>
                <Link
                  to="/demo"
                  onClick={() => setMobileMenu(false)}
                  className="rounded-lg px-3 py-2.5 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                >
                  Interactive demo
                </Link>
                <a
                  href="#faq"
                  onClick={() => setMobileMenu(false)}
                  className="rounded-lg px-3 py-2.5 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
                >
                  FAQ
                </a>
                <div className="mt-2 grid grid-cols-1 gap-2 border-t border-[var(--ism-border)] pt-3">
                  <Link to="/register" onClick={() => setMobileMenu(false)}>
                    <Button variant="primary" className="w-full">
                      Create your timetable
                    </Button>
                  </Link>
                  <Link to="/login" onClick={() => setMobileMenu(false)}>
                    <Button variant="outline" className="w-full">
                      Sign in
                    </Button>
                  </Link>
                </div>
              </div>
            </motion.div>
          )}
        </AnimatePresence>
      </header>

      {/* Architectural Hero Section */}
      <section className="relative overflow-hidden border-b border-[var(--ism-border)]">
        {/* Crisp architectural background grid masked softly at edges */}
        <div
          aria-hidden="true"
          className="ism-grid-bg pointer-events-none absolute inset-0 opacity-65 [mask-image:radial-gradient(ellipse_75%_60%_at_50%_20%,black_25%,transparent_100%)]"
        />

        <div className="relative mx-auto max-w-[1280px] px-4 pb-14 pt-12 sm:px-6 sm:pt-16 lg:pb-20 lg:pt-20">
          <div className="mx-auto max-w-[820px] text-center">
            <div className="mb-5 inline-flex items-center gap-2 rounded-full border border-[var(--ism-border-strong)]/70 bg-[var(--ism-surface)] px-3.5 py-1.5 text-[12.5px] font-medium text-[var(--ism-text-secondary)] shadow-[var(--ism-shadow-xs)]">
              <span className="h-2 w-2 rounded-full bg-[var(--ism-accent-mint)]" aria-hidden="true" />
              Designed for school principals &amp; academic coordinators
            </div>

            <h1 className="text-[36px] sm:text-[52px] lg:text-[62px] font-semibold leading-[1.06] tracking-[-0.038em] text-[var(--ism-text)]">
              Your school&apos;s entire timetable.{" "}
              <span className="text-[var(--ism-primary)]">Ready in minutes.</span>
            </h1>

            <p className="mx-auto mt-5 max-w-[640px] text-[16px] sm:text-[18px] leading-[1.6] text-[var(--ism-text-secondary)]">
              Plan teachers, classes, subjects, breaks, and daily limits in one calm workspace —
              then generate conflict-free, balanced schedules everyone can trust.
            </p>

            <div className="mt-8 flex flex-col sm:flex-row items-center justify-center gap-3">
              <Link to="/register" className="w-full sm:w-auto">
                <Button variant="primary" size="lg" className="w-full sm:w-auto px-6">
                  Create your timetable <ArrowRight className="h-4 w-4" />
                </Button>
              </Link>
              <Link to="/demo" className="w-full sm:w-auto">
                <Button variant="outline" size="lg" className="w-full sm:w-auto px-6">
                  <Play className="h-4 w-4" /> Try interactive demo
                </Button>
              </Link>
            </div>

            {/* Clean capability bar */}
            <div className="mt-7 flex flex-wrap items-center justify-center gap-x-5 gap-y-2 text-[13px] text-[var(--ism-text-secondary)]">
              {TRUST_POINTS.map((point) => (
                <span key={point} className="inline-flex items-center gap-1.5">
                  <Check className="h-3.5 w-3.5 text-[var(--ism-accent-mint)]" aria-hidden="true" />
                  {point}
                </span>
              ))}
            </div>
          </div>

          {/* Interactive Product Storytelling Frame */}
          <div className="mt-12 overflow-hidden rounded-2xl border border-[var(--ism-border-strong)]/80 bg-[var(--ism-surface)] shadow-[var(--ism-shadow-lg)]">
            {/* App Frame Header */}
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/60 px-4 py-3">
              <div className="flex flex-wrap items-center gap-3">
                <div className="flex items-center gap-1.5" aria-hidden="true">
                  <span className="h-2.5 w-2.5 rounded-full bg-[var(--ism-border-strong)]" />
                  <span className="h-2.5 w-2.5 rounded-full bg-[var(--ism-border-strong)]" />
                  <span className="h-2.5 w-2.5 rounded-full bg-[var(--ism-border-strong)]" />
                </div>

                {/* Animated mode pill tabs */}
                <div className="inline-flex rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] p-0.5">
                  {[
                    { id: "schedule" as const, label: "Live timetable" },
                    { id: "balance" as const, label: "Quality impact", icon: BarChart3 },
                  ].map((tab) => {
                    const active = previewTab === tab.id;
                    return (
                      <button
                        key={tab.id}
                        type="button"
                        aria-pressed={active}
                        onClick={() => setPreviewTab(tab.id)}
                        className={cn(
                          "relative rounded-md px-3 py-1 text-[12.5px] font-medium transition-colors cursor-pointer",
                          active ? "text-white" : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
                        )}
                      >
                        {active && (
                          <motion.span
                            layoutId="hero-preview-mode"
                            className="absolute inset-0 rounded-md bg-[var(--ism-navy)] dark:bg-[var(--ism-primary)]"
                            transition={{ type: "spring", stiffness: 450, damping: 34 }}
                          />
                        )}
                        <span className="relative z-10 inline-flex items-center gap-1.5">
                          {tab.id === "balance" && <BarChart3 className="h-3.5 w-3.5" />}
                          {tab.label}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </div>

              {previewTab === "schedule" && (
                <div className="flex flex-wrap items-center gap-2">
                  <div className="inline-flex rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] p-0.5">
                    {[
                      { id: 0 as const, label: "Class V G1" },
                      { id: 1 as const, label: "Class IX G1" },
                      { id: 2 as const, label: "Teacher T1" },
                    ].map((opt) => (
                      <button
                        key={opt.id}
                        type="button"
                        aria-pressed={previewEntity === opt.id}
                        onClick={() => setPreviewEntity(opt.id)}
                        className={cn(
                          "rounded-md px-2.5 py-1 text-[12px] font-medium transition-colors cursor-pointer",
                          previewEntity === opt.id
                            ? "bg-[var(--ism-primary)] text-white"
                            : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
                        )}
                      >
                        {opt.label}
                      </button>
                    ))}
                  </div>
                  <button
                    type="button"
                    onClick={() => setPreviewStage((s) => (s === 1 ? 0 : 1))}
                    className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[12px] font-medium text-[var(--ism-text)] hover:bg-[var(--ism-surface-muted)] cursor-pointer transition-colors"
                  >
                    <Sparkles className="h-3.5 w-3.5 text-[var(--ism-primary)]" />
                    {previewStage === 1 ? "Balanced" : "First draft"}
                  </button>
                </div>
              )}
            </div>

            {/* Frame Content */}
            <AnimatePresence mode="wait">
              {previewTab === "schedule" ? (
                <motion.div
                  key={`sched-${previewEntity}-${previewStage}`}
                  initial={{ opacity: 0.7 }}
                  animate={{ opacity: 1 }}
                  exit={{ opacity: 0.7 }}
                  transition={{ duration: 0.14 }}
                  className="p-3 sm:p-5"
                >
                  <TimetableGrid
                    model={compactHeroModel}
                    onSelectLesson={setSelectedLesson}
                  />
                </motion.div>
              ) : (
                <motion.div
                  key="balance"
                  initial={{ opacity: 0, y: 6 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0 }}
                  transition={{ duration: 0.18 }}
                  className="grid gap-6 p-5 sm:p-8 lg:grid-cols-[0.85fr_1.15fr] lg:items-center"
                >
                  <div className="space-y-3">
                    <Badge tone="success">
                      <CheckCircle2 className="h-3 w-3" /> 0 scheduling conflicts
                    </Badge>
                    <h3 className="text-[28px] sm:text-[32px] font-semibold tracking-[-0.03em] text-[var(--ism-text)] tabular-nums">
                      36% smoother school week
                    </h3>
                    <p className="text-[14.5px] leading-relaxed text-[var(--ism-text-secondary)]">
                      In our sample 44-teacher, 22-class school (1,096 weekly periods), automatic
                      balancing dramatically lowers teacher idle gaps, spreads subjects evenly, and
                      keeps double labs unbroken.
                    </p>
                    <Link to="/demo" className="inline-block pt-1">
                      <Button variant="primary" size="sm">
                        Explore full comparison <ArrowRight className="h-3.5 w-3.5" />
                      </Button>
                    </Link>
                  </div>
                  <div className="space-y-4 rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/55 p-5">
                    {DEMO_QUALITY_METRICS.slice(0, 4).map((m) => (
                      <div key={m.id} className="space-y-1.5">
                        <div className="flex items-center justify-between gap-2 text-[13.5px]">
                          <span className="font-medium text-[var(--ism-text)]">{m.label}</span>
                          <span className="text-[var(--ism-text-secondary)] tabular-nums">
                            {m.initialRaw} →{" "}
                            <strong className="text-[var(--ism-success)]">{m.finalRaw}</strong>
                          </span>
                        </div>
                        <div className="h-2.5 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                          <motion.div
                            initial={{ width: "100%" }}
                            animate={{ width: `${Math.max(8, Math.round((m.finalRaw / m.initialRaw) * 100))}%` }}
                            transition={{ duration: 0.55, ease: [0.22, 1, 0.36, 1] }}
                            className="h-full rounded-full bg-[var(--ism-primary)]"
                          />
                        </div>
                      </div>
                    ))}
                  </div>
                </motion.div>
              )}
            </AnimatePresence>

            {/* App Frame Footer */}
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 px-4 py-3 text-[12.5px] text-[var(--ism-text-secondary)]">
              <span>
                Sample 44-teacher school (Mon–Thu 9 periods, short Friday 5, Sat 9) · Click any
                lesson card for details
              </span>
              <Link
                to="/demo"
                className="inline-flex items-center gap-1 font-semibold text-[var(--ism-primary-text)] hover:underline"
              >
                Open full weekly demo <ArrowRight className="h-3.5 w-3.5" />
              </Link>
            </div>
          </div>
        </div>
      </section>

      {/* Feature Grid */}
      <section id="features" className="bg-[var(--ism-surface)] py-16 lg:py-24">
        <div className="mx-auto max-w-[1280px] px-4 sm:px-6">
          <div className="max-w-2xl">
            <Badge tone="brand">Built for real schools</Badge>
            <h2 className="mt-3 text-[28px] sm:text-[36px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
              Every rule principals balance — handled automatically.
            </h2>
            <p className="mt-3 text-[15.5px] leading-relaxed text-[var(--ism-text-secondary)]">
              No rigid templates forcing every day to match. Configure your school once and keep
              every teacher, class, and lab period organized.
            </p>
          </div>

          <div className="mt-10 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            {FEATURES.map((f, idx) => {
              const Icon = f.icon;
              return (
                <motion.div
                  key={f.title}
                  initial={{ opacity: 0, y: 12 }}
                  whileInView={{ opacity: 1, y: 0 }}
                  viewport={{ once: true, amount: 0.15 }}
                  transition={{ duration: 0.28, delay: (idx % 4) * 0.04 }}
                  className="group rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/55 p-5 transition-all duration-150 hover:-translate-y-0.5 hover:border-[var(--ism-border-strong)] hover:shadow-[var(--ism-shadow-sm)]"
                >
                  <div className="inline-flex h-10 w-10 items-center justify-center rounded-lg border border-[var(--ism-primary)]/15 bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)] transition-transform duration-150 group-hover:scale-105">
                    <Icon className="h-[18px] w-[18px]" />
                  </div>
                  <h3 className="mt-4 text-[15.5px] font-semibold tracking-[-0.015em] text-[var(--ism-text)]">
                    {f.title}
                  </h3>
                  <p className="mt-1.5 text-[14px] leading-relaxed text-[var(--ism-text-secondary)]">
                    {f.body}
                  </p>
                </motion.div>
              );
            })}
          </div>
        </div>
      </section>

      {/* Three-Step Workflow */}
      <section
        id="how-it-works"
        className="border-t border-[var(--ism-border)] py-16 lg:py-24"
      >
        <div className="mx-auto max-w-[1280px] px-4 sm:px-6">
          <div className="grid gap-10 lg:grid-cols-[1.05fr_0.95fr] lg:items-center">
            <div>
              <Badge tone="neutral">Simple workflow</Badge>
              <h2 className="mt-3 text-[28px] sm:text-[36px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
                From blank academic year to published timetable.
              </h2>
              <div className="mt-8 space-y-6">
                {WORKFLOW_STEPS.map((s) => (
                  <div key={s.step} className="flex gap-4">
                    <span className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-[var(--ism-border-strong)] bg-[var(--ism-surface)] text-[12.5px] font-semibold text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)] tabular-nums">
                      {s.step}
                    </span>
                    <div>
                      <h3 className="text-[16px] font-semibold text-[var(--ism-text)]">
                        {s.title}
                      </h3>
                      <p className="mt-1 text-[14.5px] leading-relaxed text-[var(--ism-text-secondary)]">
                        {s.desc}
                      </p>
                    </div>
                  </div>
                ))}
              </div>
            </div>

            {/* Clean Visual Summary Card */}
            <div className="rounded-2xl border border-[var(--ism-border)] bg-[var(--ism-surface)] p-6 sm:p-7 shadow-[var(--ism-shadow-sm)]">
              <div className="flex items-center justify-between gap-2">
                <span className="text-[12px] font-semibold uppercase tracking-[0.05em] text-[var(--ism-text-muted)]">
                  Sample school result
                </span>
                <Badge tone="success">
                  <CheckCircle2 className="h-3 w-3" /> 0 conflicts
                </Badge>
              </div>
              <div className="mt-4 grid grid-cols-3 gap-3">
                {[
                  { label: "Teachers", value: "44" },
                  { label: "Classes", value: "22" },
                  { label: "Weekly periods", value: "1,096" },
                ].map((stat) => (
                  <div
                    key={stat.label}
                    className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-bg)]/60 p-3 text-center"
                  >
                    <p className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)] tabular-nums">
                      {stat.value}
                    </p>
                    <p className="mt-0.5 text-[11.5px] text-[var(--ism-text-secondary)]">
                      {stat.label}
                    </p>
                  </div>
                ))}
              </div>
              <div className="mt-6 space-y-3 border-t border-[var(--ism-border)] pt-5">
                {DEMO_QUALITY_METRICS.slice(0, 3).map((m) => (
                  <div key={m.id} className="space-y-1">
                    <div className="flex items-center justify-between text-[13.5px]">
                      <span className="font-medium text-[var(--ism-text)]">{m.label}</span>
                      <span className="text-[var(--ism-text-secondary)] tabular-nums">
                        {m.initialRaw} →{" "}
                        <strong className="text-[var(--ism-text)]">{m.finalRaw}</strong>
                      </span>
                    </div>
                    <div className="h-2 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                      <div
                        className="h-full rounded-full bg-[var(--ism-primary)]"
                        style={{
                          width: `${Math.max(8, Math.round((m.finalRaw / m.initialRaw) * 100))}%`,
                        }}
                      />
                    </div>
                  </div>
                ))}
              </div>
              <div className="mt-6">
                <Link to="/demo">
                  <Button variant="outline" size="sm" className="w-full">
                    Try interactive demo <ArrowRight className="h-3.5 w-3.5" />
                  </Button>
                </Link>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* FAQ */}
      <section
        id="faq"
        className="border-t border-[var(--ism-border)] bg-[var(--ism-surface)] py-16 lg:py-20"
      >
        <div className="mx-auto max-w-3xl px-4 sm:px-6">
          <h2 className="text-center text-[26px] sm:text-[34px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
            Frequently asked questions
          </h2>
          <div className="mt-8 divide-y divide-[var(--ism-border)] rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/45">
            {FAQS.map((item, i) => {
              const open = openFaq === i;
              return (
                <div key={item.q}>
                  <button
                    type="button"
                    aria-expanded={open}
                    onClick={() => setOpenFaq(open ? null : i)}
                    className="flex w-full items-center justify-between gap-4 px-5 py-4 text-left text-[15px] font-medium text-[var(--ism-text)] cursor-pointer hover:bg-[var(--ism-surface-muted)]/60 transition-colors"
                  >
                    <span>{item.q}</span>
                    <ChevronDown
                      className={cn(
                        "h-4 w-4 shrink-0 text-[var(--ism-text-muted)] transition-transform duration-200",
                        open && "rotate-180"
                      )}
                    />
                  </button>
                  <AnimatePresence initial={false}>
                    {open && (
                      <motion.div
                        initial={{ opacity: 0, height: 0 }}
                        animate={{ opacity: 1, height: "auto" }}
                        exit={{ opacity: 0, height: 0 }}
                        transition={{ duration: 0.18 }}
                        className="overflow-hidden"
                      >
                        <p className="px-5 pb-4 text-[14px] leading-relaxed text-[var(--ism-text-secondary)]">
                          {item.a}
                        </p>
                      </motion.div>
                    )}
                  </AnimatePresence>
                </div>
              );
            })}
          </div>
        </div>
      </section>

      {/* Deep Midnight-Navy Closing CTA */}
      <section className="relative overflow-hidden bg-[#0B1220] py-16 text-white lg:py-20">
        <div
          aria-hidden="true"
          className="ism-grid-bg-dark pointer-events-none absolute inset-0 [mask-image:radial-gradient(ellipse_70%_70%_at_50%_50%,black_20%,transparent_100%)]"
        />
        <div className="relative mx-auto max-w-2xl px-4 text-center sm:px-6">
          <h2 className="text-[28px] sm:text-[38px] font-semibold tracking-[-0.03em]">
            Build next term&apos;s timetable with confidence.
          </h2>
          <p className="mt-3 text-[15.5px] leading-relaxed text-slate-300">
            Start with our sample school in seconds, or set up your own school workspace free.
          </p>
          <div className="mt-7 flex flex-col sm:flex-row items-center justify-center gap-3">
            <Link to="/register" className="w-full sm:w-auto">
              <Button variant="primary" size="lg" className="w-full sm:w-auto px-6">
                Create your timetable <ArrowRight className="h-4 w-4" />
              </Button>
            </Link>
            <Link to="/demo" className="w-full sm:w-auto">
              <Button
                variant="outline"
                size="lg"
                className="w-full sm:w-auto border-white/20 bg-white/5 px-6 text-white hover:bg-white/10"
              >
                Try interactive demo
              </Button>
            </Link>
          </div>
        </div>
      </section>

      {/* Footer */}
      <footer className="border-t border-[var(--ism-border)] bg-[var(--ism-surface)] py-10">
        <div className="mx-auto flex max-w-[1280px] flex-col items-start justify-between gap-6 px-4 sm:flex-row sm:items-center sm:px-6">
          <div className="space-y-1.5">
            <BrandLogo />
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              Academic scheduling designed for school principals and coordinators.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-6 text-[13.5px] font-medium text-[var(--ism-text-secondary)]">
            <Link to="/demo" className="hover:text-[var(--ism-text)]">
              Interactive demo
            </Link>
            <Link to="/login" className="hover:text-[var(--ism-text)]">
              Sign in
            </Link>
            <Link to="/register" className="hover:text-[var(--ism-text)]">
              Create your timetable
            </Link>
          </div>
        </div>
      </footer>

      <LessonDetailsDialog detail={selectedLesson} onClose={() => setSelectedLesson(null)} />
    </div>
  );
}
