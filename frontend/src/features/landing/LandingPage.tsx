import { useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { AnimatePresence, motion } from "motion/react";
import {
  ArrowRight,
  CalendarClock,
  CheckCircle2,
  ChevronDown,
  FileSpreadsheet,
  Layers,
  LockKeyhole,
  Menu,
  Play,
  ShieldCheck,
  SlidersHorizontal,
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

const FEATURES = [
  {
    icon: ShieldCheck,
    title: "Conflict-free hard rules",
    body: "Enforces zero teacher or class double-bookings, exact weekly period counts, and mandatory break boundaries before any schedule is accepted.",
  },
  {
    icon: Users,
    title: "Teacher workload limits",
    body: "Set daily maximums, weekly caps, consecutive teaching limits, required free periods, and exact availability per academic year.",
  },
  {
    icon: UserCheck,
    title: "Principal teaching profile",
    body: "Principals who also teach configure their own reduced daily and weekly teaching limits alongside school administration.",
  },
  {
    icon: CalendarClock,
    title: "Variable academic calendars",
    body: "Support 5- or 6-day weeks, short Fridays, non-standard weekends, custom period lengths, recess, and assembly blocks.",
  },
  {
    icon: Layers,
    title: "Mandatory double blocks",
    body: "Keep lab and practical sessions strictly adjacent within the same break group — never split across recess or day boundaries.",
  },
  {
    icon: Sparkles,
    title: "Quality optimization",
    body: "Two-stage CP-SAT optimization minimizes teacher idle gaps, balances daily load, spreads subjects, and reduces back-to-back repeats.",
  },
  {
    icon: LockKeyhole,
    title: "Locked placements",
    body: "Pin fixed assemblies, special labs, or senior teacher periods in place while the scheduler builds cleanly around them.",
  },
  {
    icon: FileSpreadsheet,
    title: "Printing & exports (evolving)",
    body: "Print-optimized views and sample Excel exports work in the interactive demo today; school-wide PDF/Excel reporting arrives in upcoming releases.",
  },
];

const FAQS = [
  {
    q: "Is iSM Timetables ready for live school timetable generation today?",
    a: "School registration, academic calendars, teacher policies, classes, curriculum, assignments, rule profiles, and locked lessons are implemented in the backend. The two-stage CP-SAT scheduling engine is verified in backend tests, while persistent job APIs, multiple alternatives, and live UI generation workflows are being built in upcoming phases.",
  },
  {
    q: "Does the demo show real school records?",
    a: "No. Every timetable in the public demo comes from a static, synthetic 44-teacher / 22-class / 1,096-period school created solely for engineering verification.",
  },
  {
    q: "Can a principal also teach classes?",
    a: "Yes. During onboarding, principals choose whether they will teach this academic year and set daily, weekly, and administrative free-period rules just like any faculty member.",
  },
  {
    q: "What calendars are supported?",
    a: "Calendars are fully configurable per academic year — including 5- or 6-day weeks, shorter Fridays, non-standard weekends, custom slot durations, recess, and assembly breaks.",
  },
];

export default function LandingPage() {
  const [mobileMenu, setMobileMenu] = useState(false);
  const [previewEntity, setPreviewEntity] = useState<0 | 1 | 2>(0);
  const [previewStage, setPreviewStage] = useState<0 | 1>(1);
  const [selectedLesson, setSelectedLesson] = useState<SelectedLessonDetail | null>(null);
  const [openFaq, setOpenFaq] = useState<number | null>(0);

  const previewModel = useMemo(
    () => buildDemoTimetable(previewEntity, previewStage),
    [previewEntity, previewStage]
  );

  // Trim rows to P1–P6 + recess for clean compact hero frame while keeping variable Friday visible
  const compactHeroModel = useMemo(() => {
    const allowed = new Set(["p1", "p2", "p3", "recess", "p4", "p5", "p6"]);
    return {
      ...previewModel,
      rows: previewModel.rows.filter((r) => allowed.has(r.rowId)),
    };
  }, [previewModel]);

  return (
    <div className="min-h-screen bg-[var(--ism-bg)] text-[var(--ism-text)]">
      {/* Sticky Header */}
      <header className="sticky top-0 z-40 border-b border-[var(--ism-border)] bg-[var(--ism-surface)]/90 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-[1280px] items-center justify-between gap-4 px-4 sm:px-6">
          <Link to="/" className="shrink-0">
            <BrandLogo />
          </Link>

          <nav aria-label="Primary navigation" className="hidden md:flex items-center gap-7 text-[13.5px] font-medium text-[var(--ism-text-secondary)]">
            <a href="#features" className="hover:text-[var(--ism-text)] transition-colors">Features</a>
            <a href="#how-it-works" className="hover:text-[var(--ism-text)] transition-colors">How it works</a>
            <Link to="/demo" className="hover:text-[var(--ism-text)] transition-colors">Interactive demo</Link>
            <a href="#faq" className="hover:text-[var(--ism-text)] transition-colors">FAQ</a>
          </nav>

          <div className="hidden md:flex items-center gap-2.5">
            <ThemeToggle />
            <Link to="/login">
              <Button variant="ghost" size="sm">Sign in</Button>
            </Link>
            <Link to="/register">
              <Button variant="primary" size="sm">Get started</Button>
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
              <div className="flex flex-col gap-1 px-4 py-3 text-[14px] font-medium">
                <a href="#features" onClick={() => setMobileMenu(false)} className="rounded-lg px-3 py-2 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]">Features</a>
                <a href="#how-it-works" onClick={() => setMobileMenu(false)} className="rounded-lg px-3 py-2 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]">How it works</a>
                <Link to="/demo" onClick={() => setMobileMenu(false)} className="rounded-lg px-3 py-2 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]">Interactive demo</Link>
                <a href="#faq" onClick={() => setMobileMenu(false)} className="rounded-lg px-3 py-2 text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]">FAQ</a>
                <div className="mt-2 grid grid-cols-2 gap-2 border-t border-[var(--ism-border)] pt-3">
                  <Link to="/login" onClick={() => setMobileMenu(false)}>
                    <Button variant="outline" className="w-full">Sign in</Button>
                  </Link>
                  <Link to="/register" onClick={() => setMobileMenu(false)}>
                    <Button variant="primary" className="w-full">Get started</Button>
                  </Link>
                </div>
              </div>
            </motion.div>
          )}
        </AnimatePresence>
      </header>

      {/* Hero Section */}
      <section className="mx-auto max-w-[1280px] px-4 pb-16 pt-12 sm:px-6 sm:pt-16 lg:pb-24 lg:pt-20">
        <motion.div
          initial={{ opacity: 0, y: 12 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.35, ease: [0.22, 1, 0.36, 1] }}
          className="mx-auto max-w-3xl text-center"
        >
          <div className="mb-4 inline-flex items-center gap-2 rounded-full border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 py-1 text-[12.5px] font-medium text-[var(--ism-text-secondary)] shadow-[var(--ism-shadow-xs)]">
            <span className="h-2 w-2 rounded-full bg-[var(--ism-accent-mint)]" aria-hidden="true" />
            Purpose-built for school principals · Early access development
          </div>
          <h1 className="text-[34px] sm:text-[48px] lg:text-[56px] font-semibold leading-[1.08] tracking-[-0.035em] text-[var(--ism-text)]">
            Your entire school timetable, organized.
          </h1>
          <p className="mx-auto mt-5 max-w-2xl text-[15.5px] sm:text-[17.5px] leading-relaxed text-[var(--ism-text-secondary)]">
            Configure teachers, classes, subjects, variable daily periods, and scheduling rules
            in one calm workspace — backed by a constraint-based engine built for conflict-free schedules.
          </p>
          <div className="mt-8 flex flex-wrap items-center justify-center gap-3">
            <Link to="/register">
              <Button variant="primary" size="lg">
                Get started <ArrowRight className="h-4 w-4" />
              </Button>
            </Link>
            <Link to="/demo">
              <Button variant="outline" size="lg">
                <Play className="h-4 w-4" /> Explore demo
              </Button>
            </Link>
          </div>
        </motion.div>

        {/* Live Interactive Product Preview Browser Frame */}
        <motion.div
          initial={{ opacity: 0, y: 20 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.45, delay: 0.08, ease: [0.22, 1, 0.36, 1] }}
          className="mt-12 overflow-hidden rounded-2xl border border-[var(--ism-border-strong)]/80 bg-[var(--ism-surface)] shadow-[var(--ism-shadow-lg)]"
        >
          {/* Browser Chrome */}
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/70 px-4 py-2.5">
            <div className="flex items-center gap-2">
              <div className="flex items-center gap-1.5" aria-hidden="true">
                <span className="h-2.5 w-2.5 rounded-full bg-[var(--ism-border-strong)]" />
                <span className="h-2.5 w-2.5 rounded-full bg-[var(--ism-border-strong)]" />
                <span className="h-2.5 w-2.5 rounded-full bg-[var(--ism-border-strong)]" />
              </div>
              <span className="ml-2 rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 py-0.5 text-[11.5px] font-medium text-[var(--ism-text-secondary)]">
                Demo preview · Synthetic 44-teacher school (P1–P6 excerpt)
              </span>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <div className="inline-flex rounded-lg bg-[var(--ism-surface)] p-0.5 border border-[var(--ism-border)]">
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
                className="inline-flex h-7 items-center gap-1.5 rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[12px] font-medium text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)] cursor-pointer transition-colors"
              >
                <SlidersHorizontal className="h-3 w-3" />
                {previewStage === 1 ? "Optimized" : "Initial"}
              </button>
            </div>
          </div>

          <div className="p-3 sm:p-5">
            <TimetableGrid
              model={compactHeroModel}
              onSelectLesson={setSelectedLesson}
            />
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 px-4 py-2.5 text-[12px] text-[var(--ism-text-secondary)]">
            <span>Click any lesson card to inspect placement details, locks, and double blocks.</span>
            <Link to="/demo" className="inline-flex items-center gap-1 font-medium text-[var(--ism-primary-text)] hover:underline">
              Open full 9-period demo <ArrowRight className="h-3.5 w-3.5" />
            </Link>
          </div>
        </motion.div>
      </section>

      {/* Features */}
      <section id="features" className="border-t border-[var(--ism-border)] bg-[var(--ism-surface)] py-16 lg:py-24">
        <div className="mx-auto max-w-[1280px] px-4 sm:px-6">
          <div className="max-w-2xl">
            <Badge tone="brand">Capabilities</Badge>
            <h2 className="mt-3 text-[28px] sm:text-[34px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
              Built around how schools actually schedule.
            </h2>
            <p className="mt-3 text-[15px] leading-relaxed text-[var(--ism-text-secondary)]">
              No rigid templates that force every day to look the same. Every rule maps directly
              to real institutional constraints principals manage every term.
            </p>
          </div>

          <div className="mt-10 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            {FEATURES.map((f, idx) => {
              const Icon = f.icon;
              return (
                <motion.div
                  key={f.title}
                  initial={{ opacity: 1, y: 10 }}
                  whileInView={{ opacity: 1, y: 0 }}
                  viewport={{ once: true, amount: 0.15 }}
                  transition={{ duration: 0.28, delay: (idx % 4) * 0.04 }}
                  className="rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/55 p-5 transition-colors hover:border-[var(--ism-border-strong)]"
                >
                  <div className="inline-flex h-9 w-9 items-center justify-center rounded-lg bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]">
                    <Icon className="h-[18px] w-[18px]" />
                  </div>
                  <h3 className="mt-4 text-[15px] font-semibold tracking-[-0.015em] text-[var(--ism-text)]">
                    {f.title}
                  </h3>
                  <p className="mt-1.5 text-[13.5px] leading-relaxed text-[var(--ism-text-secondary)]">
                    {f.body}
                  </p>
                </motion.div>
              );
            })}
          </div>
        </div>
      </section>

      {/* How it works + Local Benchmark Preview */}
      <section id="how-it-works" className="py-16 lg:py-24">
        <div className="mx-auto max-w-[1280px] px-4 sm:px-6">
          <div className="grid gap-10 lg:grid-cols-[1.05fr_0.95fr] lg:items-center">
            <div>
              <Badge tone="neutral">How it works</Badge>
              <h2 className="mt-3 text-[28px] sm:text-[34px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
                Three structured steps from blank term to review.
              </h2>
              <div className="mt-8 space-y-5">
                {[
                  {
                    step: "01",
                    title: "Configure your school",
                    desc: "Set your academic year, working days, custom period lengths, recess breaks, and your own teaching limit as principal.",
                  },
                  {
                    step: "02",
                    title: "Assign teachers and subjects",
                    desc: "Add standards, divisions, weekly subject requirements, mandatory double blocks, eligibility, and hard availability rules.",
                  },
                  {
                    step: "03",
                    title: "Generate and review your timetable",
                    desc: "Run feasibility-first scheduling followed by quality optimization to cut idle gaps and balance daily load (job API integration in upcoming phase).",
                  },
                ].map((s) => (
                  <div key={s.step} className="flex gap-4">
                    <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] text-[12px] font-semibold text-[var(--ism-primary-text)] tabular-nums">
                      {s.step}
                    </span>
                    <div>
                      <h3 className="text-[15.5px] font-semibold text-[var(--ism-text)]">{s.title}</h3>
                      <p className="mt-1 text-[14px] leading-relaxed text-[var(--ism-text-secondary)]">{s.desc}</p>
                    </div>
                  </div>
                ))}
              </div>
            </div>

            {/* Honest Local Synthetic Benchmark Showcase */}
            <div className="rounded-2xl border border-[var(--ism-border)] bg-[var(--ism-surface)] p-6 shadow-[var(--ism-shadow-sm)]">
              <div className="flex items-center justify-between gap-2">
                <span className="text-[12.5px] font-semibold uppercase tracking-[0.04em] text-[var(--ism-text-muted)]">
                  Local demonstration result
                </span>
                <Badge tone="success">
                  <CheckCircle2 className="h-3 w-3" /> 0 hard violations
                </Badge>
              </div>
              <p className="mt-3 text-[30px] font-semibold tracking-[-0.03em] text-[var(--ism-text)] tabular-nums">
                15,326 → 9,794
              </p>
              <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
                36.10% lower weighted penalty across a synthetic 44-teacher, 22-class, 1,096-period
                reference school (local 60-second two-stage benchmark; not a universal SLA or production guarantee).
              </p>
              <div className="mt-5 space-y-3 border-t border-[var(--ism-border)] pt-5">
                {DEMO_QUALITY_METRICS.slice(0, 3).map((m) => (
                  <div key={m.id} className="space-y-1">
                    <div className="flex items-center justify-between text-[13px]">
                      <span className="font-medium text-[var(--ism-text)]">{m.label}</span>
                      <span className="text-[var(--ism-text-secondary)] tabular-nums">
                        {m.initialRaw} → <strong className="text-[var(--ism-text)]">{m.finalRaw}</strong>
                      </span>
                    </div>
                    <div className="h-2 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                      <div
                        className="h-full rounded-full bg-[var(--ism-primary)]"
                        style={{ width: `${Math.round((m.finalRaw / m.initialRaw) * 100)}%` }}
                      />
                    </div>
                  </div>
                ))}
              </div>
              <div className="mt-5">
                <Link to="/demo">
                  <Button variant="outline" size="sm" className="w-full">
                    Compare initial vs. optimized in demo <ArrowRight className="h-3.5 w-3.5" />
                  </Button>
                </Link>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* FAQ */}
      <section id="faq" className="border-t border-[var(--ism-border)] bg-[var(--ism-surface)] py-16 lg:py-20">
        <div className="mx-auto max-w-3xl px-4 sm:px-6">
          <h2 className="text-center text-[26px] sm:text-[32px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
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
                    className="flex w-full items-center justify-between gap-4 px-5 py-4 text-left text-[14.5px] font-medium text-[var(--ism-text)] cursor-pointer hover:bg-[var(--ism-surface-muted)]/60 transition-colors"
                  >
                    <span>{item.q}</span>
                    <ChevronDown
                      className={cn("h-4 w-4 shrink-0 text-[var(--ism-text-muted)] transition-transform duration-200", open && "rotate-180")}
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
                        <p className="px-5 pb-4 text-[13.5px] leading-relaxed text-[var(--ism-text-secondary)]">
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

      {/* Footer */}
      <footer className="border-t border-[var(--ism-border)] py-10">
        <div className="mx-auto flex max-w-[1280px] flex-col items-start justify-between gap-6 px-4 sm:flex-row sm:items-center sm:px-6">
          <div className="space-y-1.5">
            <BrandLogo />
            <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
              Original academic scheduling platform. Early development preview — zero customer or availability claims implied.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-5 text-[13px] font-medium text-[var(--ism-text-secondary)]">
            <Link to="/demo" className="hover:text-[var(--ism-text)]">Interactive demo</Link>
            <Link to="/login" className="hover:text-[var(--ism-text)]">Sign in</Link>
            <Link to="/register" className="hover:text-[var(--ism-text)]">Register school</Link>
          </div>
        </div>
      </footer>

      <LessonDetailsDialog detail={selectedLesson} onClose={() => setSelectedLesson(null)} />
    </div>
  );
}
