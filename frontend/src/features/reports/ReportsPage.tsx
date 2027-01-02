import { useEffect, useMemo, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useQuery } from "@tanstack/react-query";
import {
  AlertTriangle,
  BarChart3,
  CheckCircle2,
  FileSpreadsheet,
  FileText,
  Printer,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { cn, formatNumber } from "../../lib/utilities/cn";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { dashboardApi } from "../dashboard/dashboardApi";
import {
  reportsApi,
  type ColorMode,
  type ExportScope,
  type PageSize,
  type ReportExportRequest,
  type ReportSourceSummary,
  type TimetableReportModel,
} from "./reportsApi";

function sourceKey(s: ReportSourceSummary): string {
  return s.sourceType === "VERSION" ? `v:${s.versionId}` : `a:${s.jobId}:${s.alternativeId}`;
}

function statusTone(status: string): "success" | "brand" | "warning" | "neutral" {
  if (status === "PUBLISHED") return "success";
  if (status === "DRAFT") return "brand";
  if (status === "ALTERNATIVE") return "warning";
  return "neutral";
}

const SCOPE_OPTIONS: Array<{ value: ExportScope; label: string; hint: string }> = [
  { value: "COMPLETE_PACKAGE", label: "Complete school package", hint: "Cover, index, masters, all classes, all teachers & analytics" },
  { value: "CLASS_SINGLE", label: "Individual class", hint: "One selected class timetable" },
  { value: "STANDARD", label: "Entire standard", hint: "All divisions in one standard" },
  { value: "ALL_CLASSES", label: "All classes (individual)", hint: "One sheet/page per class" },
  { value: "CONSOLIDATED_CLASSES", label: "Consolidated class master", hint: "All classes on master grid" },
  { value: "TEACHER_SINGLE", label: "Individual teacher", hint: "One selected teacher incl. principal" },
  { value: "TEACHERS_MULTIPLE", label: "Multiple teachers", hint: "Selected subset of teachers" },
  { value: "ALL_TEACHERS", label: "All teachers (individual)", hint: "One sheet/page per teacher" },
  { value: "CONSOLIDATED_TEACHERS", label: "Consolidated teacher master", hint: "All teachers on master grid" },
  { value: "WORKLOAD_REPORT", label: "Workload & analytics report", hint: "Teacher load, coverage, subject & free-period summaries" },
];

export default function ReportsPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const toast = useToast();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => dashboardApi.listAcademicYears(signal),
    enabled: Boolean(schoolId),
  });

  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
      setSelectedYearId((yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0]).id);
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const sourcesQuery = useQuery({
    queryKey: ["school", schoolId, "report-sources", selectedYearId],
    queryFn: ({ signal }) => reportsApi.listSources(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const sources = useMemo(
    () => (sourcesQuery.data?.sources ?? []).filter((s) => s.hasDisplayMetadata),
    [sourcesQuery.data]
  );

  const [selectedSourceKey, setSelectedSourceKey] = useState("");
  const [scope, setScope] = useState<ExportScope>("COMPLETE_PACKAGE");
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [pageSize, setPageSize] = useState<PageSize>("A4");
  const [colorMode, setColorMode] = useState<ColorMode>("COLOR");
  const [busyFormat, setBusyFormat] = useState<"xlsx" | "pdf" | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  // Default to current PUBLISHED timetable when available, else newest source
  useEffect(() => {
    if (sources.length === 0) {
      setSelectedSourceKey("");
      return;
    }
    if (selectedSourceKey && sources.some((s) => sourceKey(s) === selectedSourceKey)) return;
    const pub = sources.find((s) => s.status === "PUBLISHED") ?? sources[0];
    setSelectedSourceKey(sourceKey(pub));
  }, [sources, selectedSourceKey]);

  const activeSource = useMemo(
    () => sources.find((s) => sourceKey(s) === selectedSourceKey) ?? null,
    [sources, selectedSourceKey]
  );

  const baseReq = useMemo<ReportExportRequest | null>(() => {
    if (!activeSource) return null;
    return activeSource.sourceType === "VERSION"
      ? { versionId: activeSource.versionId, scope: "COMPLETE_PACKAGE", pageSize, colorMode }
      : { jobId: activeSource.jobId, alternativeId: activeSource.alternativeId, scope: "COMPLETE_PACKAGE", pageSize, colorMode };
  }, [activeSource, pageSize, colorMode]);

  const previewQuery = useQuery({
    queryKey: ["school", schoolId, "report-preview", selectedSourceKey],
    queryFn: ({ signal }) => reportsApi.preview(baseReq!, signal),
    enabled: Boolean(baseReq),
    staleTime: 60_000,
  });

  const model = previewQuery.data ?? null;

  // Reset entity selection cleanly whenever scope or source changes
  useEffect(() => {
    if (!model) {
      setSelectedIds([]);
      return;
    }
    if (scope === "CLASS_SINGLE" && model.classes.length > 0) {
      setSelectedIds([model.classes[0].classSectionId]);
    } else if (scope === "STANDARD" && model.classes.length > 0) {
      setSelectedIds([model.classes[0].standardId]);
    } else if (scope === "TEACHER_SINGLE" && model.teachers.length > 0) {
      setSelectedIds([model.teachers[0].teacherId]);
    } else if (scope === "TEACHERS_MULTIPLE" && model.teachers.length > 0) {
      setSelectedIds(model.teachers.slice(0, 3).map((t) => t.teacherId));
    } else {
      setSelectedIds([]);
    }
  }, [scope, selectedSourceKey, model]);

  const standards = useMemo(() => {
    if (!model) return [];
    const seen = new Map<string, string>();
    for (const c of model.classes) {
      if (!seen.has(c.standardId)) seen.set(c.standardId, c.standardName);
    }
    return Array.from(seen.entries()).map(([id, name]) => ({ id, name }));
  }, [model]);

  function currentExportRequest(): ReportExportRequest | null {
    if (!activeSource) return null;
    const req: ReportExportRequest = {
      scope,
      pageSize,
      colorMode,
      selectedIds: selectedIds.length > 0 ? selectedIds : undefined,
    };
    if (activeSource.sourceType === "VERSION") req.versionId = activeSource.versionId;
    else {
      req.jobId = activeSource.jobId;
      req.alternativeId = activeSource.alternativeId;
    }
    return req;
  }

  async function handleDownload(format: "xlsx" | "pdf") {
    const req = currentExportRequest();
    if (!req) return;
    setActionError(null);
    setBusyFormat(format);
    try {
      const res = format === "xlsx" ? await reportsApi.downloadXlsx(req) : await reportsApi.downloadPdf(req);
      toast.notify({
        title: `Downloaded ${res.filename}`,
        description: `${(res.bytes / 1024).toFixed(1)} KB`,
        tone: "success",
      });
    } catch (err) {
      setActionError(err instanceof Error ? err.message : "Download failed.");
    } finally {
      setBusyFormat(null);
    }
  }

  function toggleTeacherId(id: string) {
    setSelectedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  }

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<FileSpreadsheet className="h-5 w-5" />}
        title="No academic year selected"
        description="Configure an academic year and generate a timetable to export Excel and PDF reports."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  if (sourcesQuery.isSuccess && sources.length === 0) {
    return (
      <EmptyState
        icon={<FileSpreadsheet className="h-5 w-5" />}
        title="No reportable timetables yet"
        description="Generate a timetable (and optionally publish a draft) to unlock Excel, PDF, and print reports."
        action={<Link to="/app/generate"><Button>Go to Generate</Button></Link>}
      />
    );
  }

  const needsSelection =
    scope === "CLASS_SINGLE" || scope === "STANDARD" || scope === "TEACHER_SINGLE" || scope === "TEACHERS_MULTIPLE";
  const exportDisabled = !activeSource || busyFormat !== null || (needsSelection && selectedIds.length === 0);

  return (
    <div className="space-y-5">
      {/* Screen-only control header */}
      <div className="print:hidden space-y-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
              Reports &amp; export center
            </h1>
            <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">
              Excel workbooks, multilingual PDF packages (A4 &amp; A3), and ink-saving printouts tailored to each schedule version.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button
              variant="outline"
              disabled={!model}
              onClick={() => window.print()}
            >
              <Printer className="h-4 w-4" /> Print preview
            </Button>
            <Button
              variant="outline"
              disabled={exportDisabled}
              onClick={() => void handleDownload("pdf")}
            >
              <FileText className="h-4 w-4" /> {busyFormat === "pdf" ? "Generating PDF…" : "Download PDF"}
            </Button>
            <Button
              disabled={exportDisabled}
              onClick={() => void handleDownload("xlsx")}
            >
              <FileSpreadsheet className="h-4 w-4" /> {busyFormat === "xlsx" ? "Generating Excel…" : "Download Excel"}
            </Button>
          </div>
        </div>

        {actionError && (
          <ErrorPanel title="Export error" message={actionError} onRetry={() => setActionError(null)} />
        )}

        <Card className="p-4 sm:p-5 space-y-4">
          <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
            <label className="space-y-1.5 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Timetable source</span>
              <select
                aria-label="Timetable source"
                value={selectedSourceKey}
                onChange={(e) => setSelectedSourceKey(e.target.value)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                {sources.map((s) => (
                  <option key={sourceKey(s)} value={sourceKey(s)}>
                    [{s.status}] {s.versionNumber != null ? `v${s.versionNumber} · ` : ""}{s.name} ({formatNumber(s.totalPeriods)}P)
                  </option>
                ))}
              </select>
            </label>

            <label className="space-y-1.5 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Export scope</span>
              <select
                aria-label="Export scope"
                value={scope}
                onChange={(e) => setScope(e.target.value as ExportScope)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                {SCOPE_OPTIONS.map((o) => (
                  <option key={o.value} value={o.value}>{o.label}</option>
                ))}
              </select>
            </label>

            <label className="space-y-1.5 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>PDF paper size</span>
              <select
                aria-label="PDF paper size"
                value={pageSize}
                onChange={(e) => setPageSize(e.target.value as PageSize)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                <option value="A4">A4 (Portrait / Landscape)</option>
                <option value="A3">A3 Landscape (Master Grids)</option>
              </select>
            </label>

            <label className="space-y-1.5 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Color mode</span>
              <select
                aria-label="Color mode"
                value={colorMode}
                onChange={(e) => setColorMode(e.target.value as ColorMode)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                <option value="COLOR">Color (Subject tints)</option>
                <option value="MONOCHROME">Monochrome (Ink-saving)</option>
              </select>
            </label>
          </div>

          {model && scope === "CLASS_SINGLE" && (
            <label className="block max-w-xs space-y-1 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Select class</span>
              <select
                aria-label="Select class"
                value={selectedIds[0] ?? ""}
                onChange={(e) => setSelectedIds([e.target.value])}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                {model.classes.map((c) => (
                  <option key={c.classSectionId} value={c.classSectionId}>{c.displayName} ({c.occupiedPeriods}P)</option>
                ))}
              </select>
            </label>
          )}

          {model && scope === "STANDARD" && (
            <label className="block max-w-xs space-y-1 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Select standard</span>
              <select
                aria-label="Select standard"
                value={selectedIds[0] ?? ""}
                onChange={(e) => setSelectedIds([e.target.value])}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                {standards.map((st) => (
                  <option key={st.id} value={st.id}>Standard {st.name}</option>
                ))}
              </select>
            </label>
          )}

          {model && scope === "TEACHER_SINGLE" && (
            <label className="block max-w-xs space-y-1 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Select teacher</span>
              <select
                aria-label="Select teacher"
                value={selectedIds[0] ?? ""}
                onChange={(e) => setSelectedIds([e.target.value])}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                {model.teachers.map((t) => (
                  <option key={t.teacherId} value={t.teacherId}>
                    {t.displayName}{t.principalProfile ? " (Principal)" : ""}
                  </option>
                ))}
              </select>
            </label>
          )}

          {model && scope === "TEACHERS_MULTIPLE" && (
            <div className="space-y-2">
              <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
                Select teachers ({selectedIds.length} selected)
              </p>
              <div className="flex flex-wrap gap-1.5 max-h-36 overflow-y-auto rounded-lg border border-[var(--ism-border)] p-2">
                {model.teachers.map((t) => {
                  const checked = selectedIds.includes(t.teacherId);
                  return (
                    <button
                      key={t.teacherId}
                      type="button"
                      onClick={() => toggleTeacherId(t.teacherId)}
                      className={cn(
                        "rounded-full border px-2.5 py-1 text-[12px] cursor-pointer transition-colors",
                        checked
                          ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)] font-medium"
                          : "border-[var(--ism-border)] text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)]"
                      )}
                    >
                      {t.displayName}
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          {activeSource && (
            <div className="flex flex-wrap items-center gap-2 text-[12.5px]">
              <Badge tone={statusTone(activeSource.status)}>
                {activeSource.status === "PUBLISHED" && <CheckCircle2 className="h-3 w-3" />}
                {activeSource.status}
              </Badge>
              <span className="text-[var(--ism-text-secondary)]">
                {SCOPE_OPTIONS.find((o) => o.value === scope)?.hint}
              </span>
              {activeSource.stale && (
                <Badge tone="warning">
                  <AlertTriangle className="h-3 w-3" /> Older settings v{activeSource.snapshotConfigRevision} (current v{activeSource.currentConfigRevision})
                </Badge>
              )}
            </div>
          )}
        </Card>
      </div>

      {/* Live Print Preview (matches exported content 1:1!) */}
      {previewQuery.isLoading || sourcesQuery.isLoading ? (
        <Skeleton className="h-64 w-full" />
      ) : model ? (
        <PrintPreviewContent
          model={model}
          scope={scope}
          selectedIds={selectedIds}
          colorMode={colorMode}
        />
      ) : null}
    </div>
  );
}

function PrintPreviewContent({
  model,
  scope,
  selectedIds,
  colorMode,
}: {
  model: TimetableReportModel;
  scope: ExportScope;
  selectedIds: string[];
  colorMode: ColorMode;
}) {
  const mono = colorMode === "MONOCHROME";
  const showClasses = useMemo(() => {
    if (scope === "TEACHER_SINGLE" || scope === "TEACHERS_MULTIPLE" || scope === "ALL_TEACHERS"
      || scope === "CONSOLIDATED_TEACHERS" || scope === "WORKLOAD_REPORT") return [];
    if (scope === "CLASS_SINGLE") return model.classes.filter((c) => selectedIds.includes(c.classSectionId));
    if (scope === "STANDARD") return model.classes.filter((c) => selectedIds.includes(c.standardId));
    return scope === "COMPLETE_PACKAGE" ? model.classes : model.classes;
  }, [model.classes, scope, selectedIds]);

  const showTeachers = useMemo(() => {
    if (scope === "CLASS_SINGLE" || scope === "STANDARD" || scope === "ALL_CLASSES"
      || scope === "CONSOLIDATED_CLASSES" || scope === "WORKLOAD_REPORT") return [];
    if (scope === "TEACHER_SINGLE" || scope === "TEACHERS_MULTIPLE") {
      return model.teachers.filter((t) => selectedIds.includes(t.teacherId));
    }
    return model.teachers;
  }, [model.teachers, scope, selectedIds]);

  return (
    <div className={cn("ism-print-root space-y-6", mono && "ism-print-mono")}>
      <Card className="p-5 sm:p-6 space-y-4">
        <div className="flex flex-wrap items-start justify-between gap-3 border-b border-[var(--ism-border)] pb-3">
          <div>
            <h2 className="text-[19px] font-bold text-[var(--ism-text)]">{model.header.schoolName}</h2>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              AY {model.header.academicYearLabel} · {model.header.versionNumber != null ? `v${model.header.versionNumber} · ` : ""}
              {model.header.timetableName}
            </p>
          </div>
          <Badge tone={statusTone(model.header.status)}>{model.header.status}</Badge>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-4 lg:grid-cols-6 gap-3 text-[12.5px]">
          <Kpi label="Classes" value={model.stats.classCount} />
          <Kpi label="Teachers" value={`${model.stats.activeTeachingTeacherCount}/${model.stats.teacherCount}`} />
          <Kpi label="Occupied" value={`${formatNumber(model.stats.totalOccupiedPeriods)}/${formatNumber(model.stats.totalRequiredPeriods)}`} />
          <Kpi label="Locked" value={model.stats.totalLockedPeriods} />
          <Kpi label="Doubles" value={`${model.stats.totalDoubleBlocks} (${model.stats.totalDoublePeriods}P)`} />
          <Kpi label="Principal Load" value={model.stats.principalTeachingEnabled ? `${model.stats.principalWeeklyPeriods}/${model.stats.principalMaxWeeklyPeriods}` : "Off"} />
        </div>
      </Card>

      {showClasses.map((c) => (
        <Card key={c.classSectionId} className="ism-print-page p-4 sm:p-5 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-[15px] font-semibold text-[var(--ism-text)]">
              Class {c.displayName}
            </h3>
            <span className="text-[12px] text-[var(--ism-text-secondary)] tabular-nums">
              {c.occupiedPeriods}/{c.requiredPeriods}P · Cap {c.weeklyCapacity} · Unused {c.unusedPeriods} · Locked {c.lockedPeriods}
            </span>
          </div>
          <div className="overflow-x-auto">
            <ReportGridTable workingDays={model.workingDays} unifiedRows={model.unifiedRows} rows={c.rows} mono={mono} />
          </div>
        </Card>
      ))}

      {showTeachers.map((t) => (
        <Card key={t.teacherId} className="ism-print-page p-4 sm:p-5 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-[15px] font-semibold text-[var(--ism-text)]">
              {t.displayName} ({t.teacherCode}){t.principalProfile ? " — Principal" : ""}
            </h3>
            <span className="text-[12px] text-[var(--ism-text-secondary)] tabular-nums">
              {t.occupiedPeriods}/{t.maxWeeklyPeriods}P · Free {t.freePeriods} · Unavail {t.unavailablePeriods}
            </span>
          </div>
          <div className="overflow-x-auto">
            <ReportGridTable workingDays={model.workingDays} unifiedRows={model.unifiedRows} rows={t.rows} mono={mono} />
          </div>
        </Card>
      ))}

      {(scope === "WORKLOAD_REPORT" || scope === "COMPLETE_PACKAGE") && (
        <Card className="ism-print-page p-4 sm:p-5 space-y-4">
          <h3 className="flex items-center gap-2 text-[15px] font-semibold text-[var(--ism-text)]">
            <BarChart3 className="h-4 w-4" /> Teacher Workload &amp; Free-Period Summary
          </h3>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-[12px] border-collapse">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[var(--ism-text-secondary)]">
                  <th className="py-1.5 pr-2">Code</th>
                  <th className="py-1.5 pr-2">Teacher</th>
                  <th className="py-1.5 pr-2 text-right">Taught</th>
                  <th className="py-1.5 pr-2 text-right">Max</th>
                  <th className="py-1.5 pr-2 text-right">Free</th>
                  <th className="py-1.5 pr-2 text-right">Unavail</th>
                  {model.workingDays.map((d) => <th key={d.dayId} className="py-1.5 px-1 text-right">{d.dayShort}</th>)}
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)] tabular-nums">
                {model.teachers.map((t) => (
                  <tr key={t.teacherId}>
                    <td className="py-1 pr-2 font-medium">{t.displayName}</td>
                    <td className="py-1 pr-2">{t.displayName}{t.principalProfile ? " (Principal)" : ""}</td>
                    <td className="py-1 pr-2 text-right font-semibold">{t.occupiedPeriods}</td>
                    <td className="py-1 pr-2 text-right">{t.maxWeeklyPeriods}</td>
                    <td className="py-1 pr-2 text-right">{t.freePeriods}</td>
                    <td className="py-1 pr-2 text-right">{t.unavailablePeriods}</td>
                    {model.workingDays.map((d) => (
                      <td key={d.dayId} className="py-1 px-1 text-right">{t.dailyOccupied[String(d.dayOfWeek)] ?? 0}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>
      )}
    </div>
  );
}

function Kpi({ label, value }: { label: string; value: string | number }) {
  return (
    <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/50 px-3 py-2">
      <p className="text-[11px] uppercase tracking-wide text-[var(--ism-text-muted)]">{label}</p>
      <p className="mt-0.5 text-[15px] font-semibold text-[var(--ism-text)] tabular-nums">{value}</p>
    </div>
  );
}

function ReportGridTable({
  workingDays,
  unifiedRows,
  rows,
  mono,
}: {
  workingDays: TimetableReportModel["workingDays"];
  unifiedRows: TimetableReportModel["unifiedRows"];
  rows: TimetableReportModel["classes"][number]["rows"];
  mono: boolean;
}) {
  return (
    <table className="w-full min-w-[680px] table-fixed border-collapse text-[11.5px]">
      <thead>
        <tr>
          <th className="w-[84px] border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] px-1.5 py-1.5 text-center font-semibold">
            Period
          </th>
          {workingDays.map((d) => (
            <th key={d.dayId} className="border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] px-1.5 py-1.5 text-center font-semibold">
              {d.dayName}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {unifiedRows.map((rr, ri) => {
          const dayCells = rows[ri];
          if (rr.separator) {
            const allSameBreak =
              dayCells.length > 0 &&
              dayCells.every(
                (c) =>
                  c.state === "BREAK" &&
                  c.primaryText === dayCells[0].primaryText &&
                  c.timeRange === dayCells[0].timeRange
              );
            if (allSameBreak) {
              return (
                <tr key={rr.rowKey}>
                  <td colSpan={workingDays.length + 1} className="border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] py-1 text-center text-[10.5px] font-medium text-[var(--ism-text-secondary)]">
                    {rr.label} · {rr.timeRange}
                  </td>
                </tr>
              );
            }
            return (
              <tr key={rr.rowKey}>
                <th className="border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/60 px-1 py-1 text-center text-[10px] font-semibold text-[var(--ism-text-muted)]">
                  {rr.label}
                </th>
                {dayCells.map((c, ci) => (
                  <td
                    key={`${rr.rowKey}-${ci}`}
                    className={
                      c.state === "BREAK"
                        ? "border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] px-1 py-1 text-center text-[10px] font-medium text-[var(--ism-text-secondary)] tabular-nums"
                        : "border border-[var(--ism-border)] bg-[#F8FAFC] px-1 py-1 text-center text-[10px] text-[var(--ism-text-muted)]"
                    }
                  >
                    {c.state === "BREAK" ? `${c.primaryText} · ${c.timeRange ?? c.secondaryText}` : "No break"}
                  </td>
                ))}
              </tr>
            );
          }
          return (
            <tr key={rr.rowKey}>
              <th className="border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/60 px-1 py-1 text-center font-semibold tabular-nums">
                {rr.label}
                <span className="block text-[9.5px] font-normal text-[var(--ism-text-muted)]">
                  {rr.variesByDay ? "By day" : rr.timeRange}
                </span>
              </th>
              {dayCells.map((cell, ci) => {
                const bg =
                  cell.state === "OCCUPIED"
                    ? mono ? "#F3F4F6" : `${cell.colorHex ?? "#2563EB"}1A`
                    : cell.state === "UNAVAILABLE"
                      ? mono ? "#E5E7EB" : "#FEE2E2"
                      : cell.state === "NON_EXISTENT"
                        ? "#F1F5F9"
                        : "#FFFFFF";
                return (
                  <td
                    key={`${rr.rowKey}-${ci}`}
                    style={{ backgroundColor: bg }}
                    className="border border-[var(--ism-border)] px-1.5 py-1.5 text-center align-middle"
                  >
                    {rr.variesByDay && cell.timeRange && (
                      <div className="mb-0.5 text-[9px] tabular-nums text-[var(--ism-text-muted)]">
                        {cell.timeRange}
                      </div>
                    )}
                    {cell.state === "OCCUPIED" ? (
                      <>
                        <div className="font-semibold text-[var(--ism-text)]">{cell.primaryText}</div>
                        <div className="text-[10px] text-[var(--ism-text-secondary)]">{cell.secondaryText}</div>
                        {cell.note && <div className="text-[9px] text-[var(--ism-text-muted)]">{cell.note}</div>}
                      </>
                    ) : cell.state === "UNAVAILABLE" ? (
                      <span className="text-[10px] font-medium">Unavailable</span>
                    ) : cell.state === "FREE" ? (
                      <span className="text-[10px] text-[var(--ism-text-muted)]">Free</span>
                    ) : cell.state === "UNUSED_CLASS_PERIOD" ? (
                      <span className="text-[10px] text-[var(--ism-text-muted)]">Unused</span>
                    ) : (
                      <span className="text-[10px] text-[var(--ism-text-muted)]">—</span>
                    )}
                  </td>
                );
              })}
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
