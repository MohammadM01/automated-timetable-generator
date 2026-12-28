import { useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { motion } from "motion/react";
import {
  ArrowLeft,
  ArrowUpRight,
  CalendarDays,
  ChartNoAxesCombined,
  Check,
  Download,
  GraduationCap,
  Info,
  Layers,
  LockKeyhole,
  Printer,
  Users,
} from "lucide-react";
import { BrandLogo } from "../../components/shared/BrandLogo";
import { ThemeToggle } from "../../components/shared/ThemeToggle";
import { Badge, Card } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { cn } from "../../lib/utilities/cn";
import { TimetableGrid, type SelectedLessonDetail } from "../timetables/TimetableGrid";
import { LessonDetailsDialog, QualityComparison, SubjectLegend } from "../timetables/TimetableExtras";
import { buildDemoTimetable, DEMO_ENTITIES, DEMO_QUALITY_METRICS, exportDemoWorkbook } from "./demoAdapter";

export default function DemoPage() {
  const [entityId, setEntityId] = useState(0);
  const [stage, setStage] = useState<0 | 1>(1);
  const [tab, setTab] = useState<"grid" | "quality">("grid");
  const [compact, setCompact] = useState(false);
  const [highlightCode, setHighlightCode] = useState("");
  const [selectedLesson, setSelectedLesson] = useState<SelectedLessonDetail | null>(null);
  const [aboutOpen, setAboutOpen] = useState(false);
  const [exporting, setExporting] = useState(false);

  const entity = DEMO_ENTITIES[entityId];
  const isTeacher = entity.group === "teacher";
  const model = useMemo(() => buildDemoTimetable(entityId, stage), [entityId, stage]);

  function chooseEntity(id: number) {
    setEntityId(id);
    if (!DEMO_ENTITIES[id].hasInitial) setStage(1);
    setHighlightCode("");
    setTab("grid");
  }

  async function handleExport() {
    setExporting(true);
    try {
      await exportDemoWorkbook(stage);
    } finally {
      setExporting(false);
    }
  }

  return (
    <div className="min-h-screen bg-[var(--ism-bg)] text-[var(--ism-text)]">
      {/* Top Bar */}
      <header className="no-print sticky top-0 z-30 border-b border-[var(--ism-border)] bg-[var(--ism-surface)]/92 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-[1440px] items-center justify-between gap-3 px-4 sm:px-6">
          <div className="flex items-center gap-3 sm:gap-5 min-w-0">
            <Link to="/" className="shrink-0">
              <BrandLogo />
            </Link>
            <Badge tone="warning" className="hidden sm:inline-flex">
              Demo school · Static synthetic data
            </Badge>
          </div>

          <nav aria-label="Demo views" className="hidden md:flex items-center gap-1 rounded-lg bg-[var(--ism-surface-muted)] p-1">
            {[
              { id: "grid" as const, label: "Timetables", icon: CalendarDays },
              { id: "quality" as const, label: "Quality review", icon: ChartNoAxesCombined },
            ].map((item) => {
              const Icon = item.icon;
              const active = tab === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setTab(item.id)}
                  className={cn(
                    "relative inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-[13px] font-medium transition-colors cursor-pointer",
                    active
                      ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                      : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
                  )}
                >
                  <Icon className="h-4 w-4" />
                  {item.label}
                </button>
              );
            })}
          </nav>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => setAboutOpen(true)}
              aria-label="About this sample"
              className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)] cursor-pointer transition-colors"
            >
              <Info className="h-4 w-4" />
            </button>
            <ThemeToggle />
            <Link to="/">
              <Button variant="outline" size="sm">
                <ArrowLeft className="h-3.5 w-3.5" />
                <span className="hidden sm:inline">Exit demo</span>
              </Button>
            </Link>
          </div>
        </div>
        {/* Mobile tab switcher */}
        <div className="flex border-t border-[var(--ism-border)] px-4 py-1.5 md:hidden">
          <div className="grid w-full grid-cols-2 gap-1 rounded-lg bg-[var(--ism-surface-muted)] p-1">
            {[
              { id: "grid" as const, label: "Timetables" },
              { id: "quality" as const, label: "Quality review" },
            ].map((item) => (
              <button
                key={item.id}
                type="button"
                aria-pressed={tab === item.id}
                onClick={() => setTab(item.id)}
                className={cn(
                  "rounded-md py-1.5 text-[12.5px] font-medium cursor-pointer transition-colors",
                  tab === item.id
                    ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                    : "text-[var(--ism-text-secondary)]"
                )}
              >
                {item.label}
              </button>
            ))}
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-[1440px] px-4 py-6 sm:px-6 sm:py-8">
        <div className="no-print mb-5 flex flex-wrap items-end justify-between gap-4">
          <div>
            <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              Read-only interactive preview · Completely separate from school accounts
            </p>
            <h1 className="mt-1 text-[26px] sm:text-[30px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
              {tab === "grid" ? "Weekly timetable" : "Optimization quality review"}
            </h1>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button variant="outline" size="sm" onClick={() => window.print()}>
              <Printer className="h-4 w-4" />
              Print
            </Button>
            {tab === "grid" && (
              <Button variant="primary" size="sm" loading={exporting} onClick={() => void handleExport()}>
                <Download className="h-4 w-4" />
                Export sample Excel
              </Button>
            )}
          </div>
        </div>

        {/* Printable header */}
        <div className="hidden print:block mb-3 text-center">
          <p className="text-[18px] font-bold">iSM Timetables — Demo school ({model.title})</p>
          <p className="text-[12px]">{model.subtitle}</p>
        </div>

        {tab === "quality" ? (
          <motion.div
            key="quality"
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.2 }}
            className="mx-auto max-w-[920px]"
          >
            <QualityComparison
              initialPenalty={15326}
              finalPenalty={9794}
              metrics={DEMO_QUALITY_METRICS}
              subtitle="Synthetic local demonstration (44 teachers · 22 classes · 1,096 periods · 0 hard violations · 60-second two-stage run · optimality not proven)"
              action={
                <Button variant="primary" onClick={() => chooseEntity(2)}>
                  Inspect shared teacher T1 <ArrowUpRight className="h-4 w-4" />
                </Button>
              }
            />
          </motion.div>
        ) : (
          <motion.div
            key="grid"
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.2 }}
            className="space-y-4"
          >
            <Card className="overflow-hidden">
              {/* Toolbar */}
              <div className="no-print flex flex-wrap items-center justify-between gap-3 border-b border-[var(--ism-border)] px-4 py-3 sm:px-5">
                <div className="flex flex-wrap items-center gap-2.5">
                  <div className="inline-flex rounded-lg bg-[var(--ism-surface-muted)] p-1">
                    <button
                      type="button"
                      aria-pressed={!isTeacher}
                      onClick={() => chooseEntity(0)}
                      className={cn(
                        "inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-[12.5px] font-medium transition-all cursor-pointer",
                        !isTeacher
                          ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                          : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
                      )}
                    >
                      <GraduationCap className="h-3.5 w-3.5" /> Classes
                    </button>
                    <button
                      type="button"
                      aria-pressed={isTeacher}
                      onClick={() => chooseEntity(2)}
                      className={cn(
                        "inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-[12.5px] font-medium transition-all cursor-pointer",
                        isTeacher
                          ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                          : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
                      )}
                    >
                      <Users className="h-3.5 w-3.5" /> Teachers
                    </button>
                  </div>

                  <select
                    aria-label="Select class or teacher"
                    value={entityId}
                    onChange={(e) => chooseEntity(Number(e.target.value))}
                    className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] font-medium text-[var(--ism-text)] hover:border-[var(--ism-border-strong)] cursor-pointer"
                  >
                    {DEMO_ENTITIES.filter((e) => (e.group === "teacher") === isTeacher).map((e) => (
                      <option key={e.id} value={e.id}>
                        {e.group === "class" ? `Class ${e.label}` : e.label}
                      </option>
                    ))}
                  </select>
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  <Button variant="outline" size="sm" onClick={() => setCompact((c) => !c)}>
                    <Layers className="h-3.5 w-3.5" />
                    {compact ? "Detailed" : "Compact"}
                  </Button>
                  <select
                    aria-label="Schedule version"
                    value={entity.hasInitial ? stage : 1}
                    disabled={!entity.hasInitial}
                    onChange={(e) => setStage(Number(e.target.value) as 0 | 1)}
                    className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] font-medium text-[var(--ism-text)] hover:border-[var(--ism-border-strong)] disabled:opacity-55 cursor-pointer"
                  >
                    <option value="0">Initial feasible</option>
                    <option value="1">Optimized (60s)</option>
                  </select>
                </div>
              </div>

              {/* Grid */}
              <div className="p-3 sm:p-5">
                <TimetableGrid
                  model={model}
                  compact={compact}
                  highlightCode={highlightCode}
                  onSelectLesson={setSelectedLesson}
                />
              </div>

              {/* Footer */}
              <div className="no-print flex flex-wrap items-center justify-between gap-3 border-t border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 px-4 py-3 text-[12.5px] text-[var(--ism-text-secondary)] sm:px-5">
                <div className="flex flex-wrap items-center gap-4">
                  <span className="inline-flex items-center gap-1.5 font-medium text-[var(--ism-success)] tabular-nums">
                    <Check className="h-3.5 w-3.5" /> {model.teachingPeriodCount} teaching periods
                  </span>
                  <span className="inline-flex items-center gap-1.5">
                    <LockKeyhole className="h-3.5 w-3.5" /> Locked
                  </span>
                  <span>— No period (short Friday)</span>
                </div>
                <button
                  type="button"
                  onClick={() => setTab("quality")}
                  className="inline-flex items-center gap-1 font-medium text-[var(--ism-primary-text)] hover:underline cursor-pointer"
                >
                  Review school-wide quality <ArrowUpRight className="h-3.5 w-3.5" />
                </button>
              </div>
            </Card>

            {model.legend.length > 0 && (
              <div className="px-1">
                <SubjectLegend
                  items={model.legend}
                  selectedCode={highlightCode}
                  onSelect={setHighlightCode}
                />
              </div>
            )}
          </motion.div>
        )}
      </main>

      <LessonDetailsDialog detail={selectedLesson} onClose={() => setSelectedLesson(null)} />
      <Dialog
        open={aboutOpen}
        onClose={() => setAboutOpen(false)}
        title="About this demo workspace"
        description="Static synthetic data from local Phase 15.2 verification."
      >
        <p className="text-[13.5px] text-[var(--ism-text-secondary)] leading-relaxed">
          These read-only timetables come from a synthetic 60-second two-stage CP-SAT run
          covering 44 teachers, 22 classes, and 1,096 weekly periods (Mon–Thu 9 periods, Friday 5
          periods, Saturday 9 periods). No backend connection, real school records, or live
          generation are used in demo mode. The Excel export lazily loads a lightweight write-only
          generator (write-excel-file) strictly for these sample views.
        </p>
        <div className="mt-5 flex justify-end">
          <Link to="/register">
            <Button variant="primary" size="sm">
              Create your school workspace
            </Button>
          </Link>
        </div>
      </Dialog>
    </div>
  );
}
