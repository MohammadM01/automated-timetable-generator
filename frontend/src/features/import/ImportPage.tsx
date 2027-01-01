import { useEffect, useMemo, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useOutletContext } from "react-router-dom";
import {
  AlertCircle,
  BookOpen,
  Building2,
  Calendar,
  CalendarClock,
  CheckCircle2,
  Clock,
  Download,
  FileSpreadsheet,
  GraduationCap,
  Layers,
  Link2,
  Lock,
  ShieldCheck,
  Sliders,
  Upload,
  Users,
} from "lucide-react";
import { Badge, Card } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Input";
import { useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { dashboardApi } from "../dashboard/dashboardApi";
import {
  type ConflictMode,
  importApi,
  type ImportBatchSummary,
  type ImportCommitResult,
  type ImportPreviewResponse,
  type ImportScope,
} from "./importApi";
import { ImportWizardDialog } from "./ImportWizardDialog";

interface ModuleCardConfig {
  scope: ImportScope;
  title: string;
  description: string;
  icon: typeof Users;
  requiresYear: boolean;
  countKey?: "teachers" | "divisions" | "subjects" | "curriculum" | "assignments" | "calendarSlots" | "lockedLessons";
  prerequisite?: string;
}

const INDIVIDUAL_CARDS: ModuleCardConfig[] = [
  {
    scope: "TEACHERS",
    title: "Teachers",
    description: "Add or update faculty members using codes, names, employment types, and status.",
    icon: Users,
    requiresYear: false,
    countKey: "teachers",
  },
  {
    scope: "DIVISIONS",
    title: "Classes & divisions",
    description: "Bulk add class sections under each standard for the selected year.",
    icon: GraduationCap,
    requiresYear: true,
    countKey: "divisions",
    prerequisite: "Requires an academic year and standards.",
  },
  {
    scope: "SUBJECTS",
    title: "Subjects",
    description: "Maintain your school-wide subject catalogue, categories, and colors.",
    icon: BookOpen,
    requiresYear: false,
    countKey: "subjects",
  },
  {
    scope: "CURRICULUM",
    title: "Curriculum",
    description: "Define weekly periods, single lessons, and double blocks per standard or division.",
    icon: Layers,
    requiresYear: true,
    countKey: "curriculum",
    prerequisite: "Requires standards and subjects.",
  },
  {
    scope: "ASSIGNMENTS",
    title: "Teaching assignments",
    description: "Link teachers to class-subject pairs. Weekly periods come from curriculum.",
    icon: Link2,
    requiresYear: true,
    countKey: "assignments",
    prerequisite: "Requires teachers, classes, and curriculum.",
  },
  {
    scope: "CALENDAR",
    title: "Academic calendar",
    description: "Upload working days, period bell timings, assembly, recess, and lunch slots.",
    icon: Calendar,
    requiresYear: true,
    countKey: "calendarSlots",
    prerequisite: "Requires an academic year.",
  },
  {
    scope: "WORKLOAD",
    title: "Teacher workload",
    description: "Set daily, weekly, free-period, and consecutive limits for each teacher.",
    icon: Sliders,
    requiresYear: true,
    prerequisite: "Requires teachers and an academic year.",
  },
  {
    scope: "AVAILABILITY",
    title: "Teacher availability",
    description: "Mark unavailable, avoided, preferred, or admin-free periods.",
    icon: Clock,
    requiresYear: true,
    prerequisite: "Requires teachers and calendar timings.",
  },
  {
    scope: "ELIGIBILITY",
    title: "Teacher eligibility",
    description: "Specify which subjects and standards each teacher can teach.",
    icon: ShieldCheck,
    requiresYear: true,
    prerequisite: "Requires teachers and subjects.",
  },
  {
    scope: "LOCKED_LESSONS",
    title: "Fixed periods",
    description: "Pin specific single or double lessons to fixed days and periods.",
    icon: Lock,
    requiresYear: true,
    countKey: "lockedLessons",
    prerequisite: "Requires teaching assignments and calendar.",
  },
];

export default function ImportPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, years, setYears } = useOutletContext<AppShellContext>();
  const qc = useQueryClient();
  const { notify } = useToast();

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

  const [section, setSection] = useState<"individual" | "full">("individual");
  const [wizardCard, setWizardCard] = useState<ModuleCardConfig | null>(null);

  // ---- Complete school workbook state (preserves full 12/16-sheet flow!) ----
  const fileRef = useRef<HTMLInputElement | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [conflictMode, setConflictMode] = useState<ConflictMode>("CREATE_ONLY");
  const [preview, setPreview] = useState<ImportPreviewResponse | null>(null);
  const [commitResult, setCommitResult] = useState<ImportCommitResult | null>(null);
  const [fullError, setFullError] = useState<string | null>(null);
  const [mappingDraft, setMappingDraft] = useState<Record<string, Record<string, string>>>({});

  const selectedYear = years.find((y) => y.id === selectedYearId) ?? null;

  const countsQuery = useQuery({
    queryKey: ["school", schoolId, "import-counts", selectedYearId],
    queryFn: ({ signal }) => importApi.getModuleCounts(selectedYearId || undefined, signal),
    enabled: Boolean(schoolId),
  });

  const historyQuery = useQuery({
    queryKey: ["imports", schoolId, "history", selectedYearId],
    queryFn: ({ signal }) => importApi.listRecent(selectedYearId || undefined, signal),
    enabled: Boolean(schoolId),
  });

  const previewMut = useMutation({
    mutationFn: () => {
      if (!file) throw new Error("Choose an Excel (.xlsx) workbook first.");
      if (!selectedYearId) throw new Error("Select an academic year before importing a complete school workbook.");
      return importApi.uploadPreview({ file, academicYearId: selectedYearId, scope: "FULL_SCHOOL", conflictMode });
    },
    onSuccess: (res) => {
      setFullError(null);
      setCommitResult(null);
      setPreview(res);
      const next: Record<string, Record<string, string>> = {};
      for (const p of res.mappingProposals) next[p.sheetType] = { ...p.mappedFields };
      setMappingDraft(next);
    },
    onError: (err) => setFullError(err instanceof ApiClientError ? err.message : "Could not validate workbook."),
  });

  const remapMut = useMutation({
    mutationFn: () =>
      importApi.remapBatch(preview!.batch.id, { conflictMode, mappingOverrides: mappingDraft }),
    onSuccess: (res) => {
      setFullError(null);
      setPreview(res);
    },
    onError: (err) => setFullError(err instanceof ApiClientError ? err.message : "Could not revalidate column mapping."),
  });

  const commitMut = useMutation({
    mutationFn: () =>
      importApi.commitBatch(
        preview!.batch.id,
        { conflictMode, expectedConfigRevision: preview!.batch.baseConfigRevision },
        `full-imp-${preview!.batch.id}-${preview!.batch.baseConfigRevision}`
      ),
    onSuccess: (res) => {
      setFullError(null);
      setCommitResult(res);
      void qc.invalidateQueries({ queryKey: ["school", schoolId] });
      void qc.invalidateQueries({ queryKey: ["imports", schoolId] });
      notify({ tone: "success", title: `School import complete (${res.createdCount} added, ${res.updatedCount} updated)` });
    },
    onError: (err) => setFullError(err instanceof ApiClientError ? err.message : "Could not complete import."),
  });

  const sortedHistory = useMemo<ImportBatchSummary[]>(
    () => (historyQuery.data ?? []).slice(0, 10),
    [historyQuery.data]
  );

  const counts = countsQuery.data;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
            {selectedYear ? `Viewing academic year ${selectedYear.label}` : "School-level imports work immediately without an academic year"}
          </p>
          <h1 className="mt-1 text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Import school data
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Choose what you want to import or set up your entire school using one workbook.
          </p>
        </div>
      </div>

      {/* Primary choice switch */}
      <div role="tablist" aria-label="Import options" className="inline-flex flex-wrap gap-1 rounded-xl border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] p-1">
        <button
          type="button"
          role="tab"
          aria-selected={section === "individual"}
          onClick={() => setSection("individual")}
          className={`rounded-lg px-4 py-2 text-[13.5px] font-medium transition cursor-pointer ${
            section === "individual"
              ? "bg-[var(--ism-surface)] text-[var(--ism-text)] shadow-xs"
              : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
          }`}
        >
          1. Import individual records
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={section === "full"}
          onClick={() => setSection("full")}
          className={`rounded-lg px-4 py-2 text-[13.5px] font-medium transition cursor-pointer ${
            section === "full"
              ? "bg-[var(--ism-surface)] text-[var(--ism-text)] shadow-xs"
              : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
          }`}
        >
          2. Import complete school
        </button>
      </div>

      {/* Section 1: Individual import cards */}
      {section === "individual" && (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {INDIVIDUAL_CARDS.map((card) => {
            const Icon = card.icon;
            const currentCount = card.countKey && counts ? counts[card.countKey] : null;
            const missingYear = card.requiresYear && !selectedYearId;
            return (
              <Card key={card.scope} className="flex flex-col justify-between p-5 space-y-4">
                <div className="space-y-2.5">
                  <div className="flex items-start justify-between gap-2">
                    <div className="inline-flex h-10 w-10 items-center justify-center rounded-xl bg-[var(--ism-primary)]/10 text-[var(--ism-primary)]">
                      <Icon className="h-5 w-5" />
                    </div>
                    {currentCount !== null && (
                      <Badge tone="neutral">{currentCount} records</Badge>
                    )}
                  </div>
                  <div>
                    <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">{card.title}</h2>
                    <p className="mt-1 text-[13px] leading-relaxed text-[var(--ism-text-secondary)]">{card.description}</p>
                  </div>
                  {missingYear ? (
                    <p className="text-[12px] font-medium text-amber-700 dark:text-amber-400">
                      Select an academic year in the top bar first.
                    </p>
                  ) : card.prerequisite ? (
                    <p className="text-[12px] text-[var(--ism-text-muted)]">{card.prerequisite}</p>
                  ) : null}
                </div>
                <div className="flex flex-wrap gap-2">
                  <Button
                    variant="primary"
                    size="sm"
                    disabled={missingYear}
                    onClick={() => setWizardCard(card)}
                  >
                    <FileSpreadsheet className="h-3.5 w-3.5" /> Import Excel
                  </Button>
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => void importApi.downloadModuleTemplate(card.scope, false, selectedYearId || undefined)}
                  >
                    <Download className="h-3.5 w-3.5" /> Template
                  </Button>
                </div>
              </Card>
            );
          })}

          {/* Rooms card linking directly to Rooms page Excel manager (16-sheet compatible) */}
          <Card className="flex flex-col justify-between p-5 space-y-4">
            <div className="space-y-2.5">
              <div className="flex items-start justify-between gap-2">
                <div className="inline-flex h-10 w-10 items-center justify-center rounded-xl bg-[var(--ism-primary)]/10 text-[var(--ism-primary)]">
                  <Building2 className="h-5 w-5" />
                </div>
                {counts && <Badge tone="neutral">{counts.rooms} rooms</Badge>}
              </div>
              <div>
                <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">Rooms &amp; laboratories</h2>
                <p className="mt-1 text-[13px] leading-relaxed text-[var(--ism-text-secondary)]">
                  Manage optional classrooms, labs, equipment, capacities, and availability.
                </p>
              </div>
            </div>
            <div className="flex flex-wrap gap-2">
              <Link to="/app/rooms">
                <Button variant="primary" size="sm">
                  <FileSpreadsheet className="h-3.5 w-3.5" /> Open Rooms import
                </Button>
              </Link>
              <Button variant="outline" size="sm" onClick={() => void importApi.exportRoomsExcel(selectedYearId || undefined)}>
                <Download className="h-3.5 w-3.5" /> Export Excel
              </Button>
            </div>
          </Card>
        </div>
      )}

      {/* Section 2: Complete school workbook */}
      {section === "full" && (
        <Card className="p-5 sm:p-6 space-y-5">
          <div>
            <h2 className="text-[17px] font-semibold text-[var(--ism-text)]">Complete school workbook (12 or 16 sheets)</h2>
            <p className="mt-1 text-[13px] text-[var(--ism-text-secondary)]">
              Use this when setting up an entire school in one upload — imports the 12 core sheets (calendar, standards, classes, subjects, teachers, workload, availability, curriculum, eligibility, assignments, and fixed periods).
            </p>
            <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-sky-200 bg-sky-50 px-3 py-2 text-[12.5px] text-sky-950 dark:border-sky-900/60 dark:bg-sky-950/35 dark:text-sky-100">
              <span>
                <strong>Optional 4 room sheets:</strong> If your workbook includes Rooms, Room Availability, Class Room Policies, or Subject Room Requirements, import them explicitly after core setup so room activation stays under your control.
              </span>
              <Link to="/app/rooms" className="shrink-0 font-semibold text-sky-800 hover:underline dark:text-sky-300">
                Open Rooms import →
              </Link>
            </div>
          </div>

          <div className="flex flex-wrap gap-2">
            <Button variant="outline" size="sm" onClick={() => void importApi.downloadBlankTemplate()}>
              <Download className="h-3.5 w-3.5" /> Blank master template
            </Button>
            <Button variant="outline" size="sm" onClick={() => void importApi.downloadSampleTemplate()}>
              <Download className="h-3.5 w-3.5" /> Sample school workbook
            </Button>
          </div>

          {!selectedYearId && (
            <div role="alert" className="flex items-start gap-2 rounded-lg border border-amber-300 bg-amber-50 p-3 text-[13px] text-amber-900 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200">
              <CalendarClock className="mt-0.5 h-4 w-4 shrink-0" />
              <span>Create and select an academic year in School settings before importing a complete school workbook.</span>
            </div>
          )}

          {fullError && (
            <div role="alert" className="flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
              <span>{fullError}</span>
            </div>
          )}

          <div className="grid gap-4 sm:grid-cols-[1.5fr_1fr]">
            <Field label="Upload complete workbook (.xlsx)" htmlFor="full-imp-file">
              <div className="flex items-center gap-2">
                <input
                  id="full-imp-file"
                  ref={fileRef}
                  type="file"
                  accept=".xlsx"
                  className="block w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 py-2 text-[13px]"
                  onChange={(e) => {
                    setFile(e.target.files?.[0] ?? null);
                    setPreview(null);
                    setCommitResult(null);
                    setFullError(null);
                  }}
                />
              </div>
            </Field>
            <Field label="Import mode" htmlFor="full-imp-mode">
              <select
                id="full-imp-mode"
                value={conflictMode}
                onChange={(e) => setConflictMode(e.target.value as ConflictMode)}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              >
                <option value="CREATE_ONLY">Add new records only</option>
                <option value="UPDATE_ONLY">Update matching records only</option>
                <option value="CREATE_AND_UPDATE">Add new and update existing</option>
              </select>
            </Field>
          </div>

          <div className="flex flex-wrap gap-2">
            <Button
              variant="primary"
              size="sm"
              disabled={!file || !selectedYearId}
              loading={previewMut.isPending}
              onClick={() => previewMut.mutate()}
            >
              <Upload className="h-3.5 w-3.5" /> Validate &amp; preview
            </Button>
            {preview && preview.batch.status === "NEEDS_MAPPING" && (
              <Button variant="outline" size="sm" loading={remapMut.isPending} onClick={() => remapMut.mutate()}>
                Revalidate mapping
              </Button>
            )}
            {preview && preview.batch.status === "VALIDATED" && !commitResult && (
              <Button variant="primary" size="sm" loading={commitMut.isPending} onClick={() => commitMut.mutate()}>
                <CheckCircle2 className="h-3.5 w-3.5" /> Confirm &amp; import
              </Button>
            )}
            {preview && preview.batch.errors.length > 0 && (
              <Button variant="outline" size="sm" onClick={() => void importApi.downloadErrorWorkbook(preview.batch.id)}>
                <Download className="h-3.5 w-3.5" /> Download error report
              </Button>
            )}
          </div>

          {preview && (
            <div className="space-y-3 rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/45 p-4">
              <div className="flex flex-wrap items-center gap-2">
                <Badge tone={preview.batch.status === "VALIDATED" ? "success" : preview.batch.status === "NEEDS_MAPPING" ? "warning" : "danger"}>
                  {preview.batch.status}
                </Badge>
                <span className="text-[13px] text-[var(--ism-text-secondary)]">
                  Total: {preview.batch.summary.totalRows} · Create: {preview.batch.summary.toCreate} · Update: {preview.batch.summary.toUpdate} · Errors: {preview.batch.summary.errors}
                </span>
              </div>
              {commitResult && (
                <p className="text-[13.5px] font-medium text-emerald-700 dark:text-emerald-400">
                  Import complete — created {commitResult.createdCount}, updated {commitResult.updatedCount}, skipped {commitResult.skippedCount}.
                </p>
              )}
            </div>
          )}
        </Card>
      )}

      {/* Recent Import History */}
      <Card className="p-5 sm:p-6">
        <h2 className="text-[16px] font-semibold text-[var(--ism-text)]">Recent import history</h2>
        <div className="mt-3 overflow-x-auto">
          {sortedHistory.length === 0 ? (
            <p className="text-[13px] text-[var(--ism-text-muted)]">No imports recorded yet.</p>
          ) : (
            <table className="w-full text-left text-[13px]">
              <thead className="border-b border-[var(--ism-border)] text-[12px] text-[var(--ism-text-secondary)]">
                <tr>
                  <th className="py-2 pr-3">File</th>
                  <th className="py-2 pr-3">Import type</th>
                  <th className="py-2 pr-3">Date</th>
                  <th className="py-2 pr-3 text-right">Created</th>
                  <th className="py-2 pr-3 text-right">Updated</th>
                  <th className="py-2 pr-3 text-right">Errors</th>
                  <th className="py-2">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {sortedHistory.map((h) => (
                  <tr key={h.id}>
                    <td className="py-2 pr-3 font-medium text-[var(--ism-text)]">{h.fileName}</td>
                    <td className="py-2 pr-3 text-[var(--ism-text-secondary)]">{h.scope.replaceAll("_", " ")}</td>
                    <td className="py-2 pr-3 text-[var(--ism-text-secondary)] tabular-nums">
                      {new Date(h.createdAt).toLocaleString()}
                    </td>
                    <td className="py-2 pr-3 text-right tabular-nums">{h.result?.createdCount ?? h.summary?.toCreate ?? 0}</td>
                    <td className="py-2 pr-3 text-right tabular-nums">{h.result?.updatedCount ?? h.summary?.toUpdate ?? 0}</td>
                    <td className="py-2 pr-3 text-right tabular-nums">{h.summary?.errors ?? 0}</td>
                    <td className="py-2">
                      <Badge tone={h.status === "COMMITTED" ? "success" : h.status === "VALIDATED" ? "brand" : h.status === "NEEDS_MAPPING" ? "warning" : "danger"}>
                        {h.status}
                      </Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </Card>

      {/* Reusable 5-step wizard modal for individual cards */}
      {wizardCard && (
        <ImportWizardDialog
          open={wizardCard !== null}
          onClose={() => setWizardCard(null)}
          scope={wizardCard.scope}
          title={`Import ${wizardCard.title.toLowerCase()} from Excel`}
          description={wizardCard.description}
          schoolId={schoolId}
          academicYearId={selectedYearId || undefined}
          requiresAcademicYear={wizardCard.requiresYear}
        />
      )}
    </div>
  );
}
