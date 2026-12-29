import { useEffect, useRef, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowRight,
  CheckCircle2,
  Download,
  FileSpreadsheet,
  RefreshCw,
  Upload,
} from "lucide-react";
import { Badge, Card } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { schoolApi } from "../school/schoolApi";
import {
  importApi,
  type ConflictMode,
  type ImportBatchSummary,
  type ImportCommitResult,
  type ImportScope,
  type SheetMappingProposal,
} from "./importApi";
import { ColumnMappingPanel } from "./ColumnMappingPanel";

const SCOPE_OPTIONS: Array<{ value: ImportScope; label: string }> = [
  { value: "FULL_SCHOOL", label: "Full school workbook" },
  { value: "CALENDAR", label: "Academic calendar only" },
  { value: "STANDARDS", label: "Standards only" },
  { value: "DIVISIONS", label: "Class divisions only" },
  { value: "SUBJECTS", label: "Subjects only" },
  { value: "TEACHERS", label: "Teachers only" },
  { value: "WORKLOAD", label: "Teacher workload only" },
  { value: "AVAILABILITY", label: "Teacher availability only" },
  { value: "CURRICULUM", label: "Curriculum only" },
  { value: "ELIGIBILITY", label: "Teacher eligibility only" },
  { value: "ASSIGNMENTS", label: "Teaching assignments only" },
  { value: "LOCKED_LESSONS", label: "Locked lessons only" },
];

const STEPS = [
  "Download template",
  "Upload workbook",
  "Validate & preview",
  "Confirm import",
  "Review school",
];

export default function ImportPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const toast = useToast();
  const fileRef = useRef<HTMLInputElement>(null);

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => schoolApi.listYears(signal),
    enabled: Boolean(schoolId),
  });

  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
      setSelectedYearId((yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0]).id);
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const [scope, setScope] = useState<ImportScope>("FULL_SCHOOL");
  const [conflictMode, setConflictMode] = useState<ConflictMode>("CREATE_ONLY");
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [batch, setBatch] = useState<ImportBatchSummary | null>(null);
  const [proposals, setProposals] = useState<SheetMappingProposal[]>([]);
  const [commitResult, setCommitResult] = useState<ImportCommitResult | null>(null);
  const [errorFilter, setErrorFilter] = useState<"ALL" | "ERROR" | "WARNING">("ALL");
  const [actionError, setActionError] = useState<string | null>(null);
  const [busyDownload, setBusyDownload] = useState<string | null>(null);

  const recentQuery = useQuery({
    queryKey: ["school", schoolId, "imports", selectedYearId],
    queryFn: ({ signal }) => importApi.listRecent(selectedYearId ?? undefined, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const previewMut = useMutation({
    mutationFn: () => {
      if (!selectedFile || !selectedYearId) throw new Error("Choose an academic year and .xlsx file.");
      return importApi.uploadPreview({ file: selectedFile, academicYearId: selectedYearId, scope, conflictMode });
    },
    onSuccess: (res) => {
      setActionError(null);
      setCommitResult(null);
      setBatch(res.batch);
      setProposals(res.mappingProposals);
      void recentQuery.refetch();
      toast.notify({
        tone: res.batch.summary.errors > 0 ? "danger" : "success",
        title: res.batch.summary.errors > 0 ? "Validation found issues" : "Workbook ready to import",
        description: `${res.batch.summary.toCreate} create · ${res.batch.summary.toUpdate} update · ${res.batch.summary.errors} error(s)`,
      });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err.message : "Upload failed."),
  });

  const remapMut = useMutation({
    mutationFn: (mappingOverrides: Record<string, Record<string, string>>) => {
      if (!batch) throw new Error("No active preview batch.");
      return importApi.remapBatch(batch.id, { conflictMode: batch.conflictMode, mappingOverrides });
    },
    onSuccess: (res) => {
      setActionError(null);
      setCommitResult(null);
      setBatch(res.batch);
      setProposals(res.mappingProposals);
      void recentQuery.refetch();
      toast.notify({
        tone: res.batch.status === "VALIDATED" ? "success" : "danger",
        title: res.batch.status === "VALIDATED" ? "Mapping saved & validated" : "Mapping updated",
        description: `${res.batch.summary.toCreate} create · ${res.batch.summary.toUpdate} update · ${res.batch.summary.errors} error(s)`,
      });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err.message : "Could not update column mapping."),
  });

  const commitMut = useMutation({
    mutationFn: () => {
      if (!batch) throw new Error("No validated batch.");
      return importApi.commitBatch(
        batch.id,
        { conflictMode: batch.conflictMode, expectedConfigRevision: batch.baseConfigRevision },
        `import-${batch.id}`
      );
    },
    onSuccess: (res) => {
      setActionError(null);
      setCommitResult(res);
      setBatch((prev) => (prev ? { ...prev, status: "COMMITTED", result: res } : prev));
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      toast.notify({
        tone: "success",
        title: "School configuration imported",
        description: `${res.createdCount} created · ${res.updatedCount} updated`,
      });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err.message : "Import failed."),
  });

  async function handleDownload(kind: "blank" | "sample" | "errors") {
    setBusyDownload(kind);
    try {
      if (kind === "blank") await importApi.downloadBlankTemplate();
      else if (kind === "sample") await importApi.downloadSampleTemplate();
      else if (batch) await importApi.downloadErrorWorkbook(batch.id);
    } catch (err) {
      setActionError(err instanceof Error ? err.message : "Download failed.");
    } finally {
      setBusyDownload(null);
    }
  }

  const activeStep = commitResult ? 4 : batch ? (batch.status === "VALIDATED" ? 3 : 2) : selectedFile ? 1 : 0;
  const filteredIssues = (batch?.errors ?? []).filter((e) => errorFilter === "ALL" || e.severity === errorFilter);

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<FileSpreadsheet className="h-5 w-5" />}
        title="Create an academic year first"
        description="Excel imports attach imported calendars, classes, curriculum, and assignments to an academic year."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Import school data
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Upload a formatted Excel workbook to onboard teachers, classes, curriculum, assignments, and schedules in one step.
          </p>
        </div>
        <Button variant="outline" size="sm" onClick={() => void recentQuery.refetch()}>
          <RefreshCw className="h-3.5 w-3.5" /> Refresh history
        </Button>
      </div>

      {/* Guided Stepper */}
      <div className="grid grid-cols-2 gap-2 sm:grid-cols-5">
        {STEPS.map((label, idx) => (
          <div
            key={label}
            className={cn(
              "rounded-lg border px-3 py-2 text-[12px] font-medium flex items-center gap-2",
              idx < activeStep
                ? "border-[var(--ism-success-border)] bg-[var(--ism-success-bg)]/50 text-[var(--ism-success)]"
                : idx === activeStep
                  ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                  : "border-[var(--ism-border)] text-[var(--ism-text-muted)]"
            )}
          >
            <span className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-full border border-current text-[10.5px] tabular-nums">
              {idx < activeStep ? "✓" : idx + 1}
            </span>
            <span className="truncate">{label}</span>
          </div>
        ))}
      </div>

      {actionError && <ErrorPanel title="Import error" message={actionError} onRetry={() => setActionError(null)} />}

      {/* Step 1 & 2: Templates + Upload */}
      <div className="grid gap-5 lg:grid-cols-[0.9fr_1.1fr]">
        <Card className="p-5 space-y-4 h-fit">
          <div>
            <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">1. Download Excel template</h2>
            <p className="mt-1 text-[12.5px] text-[var(--ism-text-secondary)]">
              Includes column instructions, dropdown validations, and stable code links across all 11 school sheets.
            </p>
          </div>
          <div className="flex flex-col gap-2.5">
            <Button variant="primary" size="sm" loading={busyDownload === "blank"} onClick={() => void handleDownload("blank")}>
              <Download className="h-4 w-4" /> Download blank template (.xlsx)
            </Button>
            <Button variant="outline" size="sm" loading={busyDownload === "sample"} onClick={() => void handleDownload("sample")}>
              <FileSpreadsheet className="h-4 w-4" /> Download sample school workbook (.xlsx)
            </Button>
          </div>
          <p className="text-[11.5px] text-[var(--ism-text-muted)] leading-relaxed">
            The sample workbook contains a fictional 44-teacher, 22-class school (1,096 weekly periods) for safe testing. Do not upload formulas or macros.
          </p>
        </Card>

        <Card className="p-5 space-y-4">
          <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">2. Upload &amp; validate workbook</h2>
          <div className="grid gap-3 sm:grid-cols-2">
            <label className="space-y-1 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Import scope</span>
              <select
                value={scope}
                onChange={(e) => setScope(e.target.value as ImportScope)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px] text-[var(--ism-text)]"
              >
                {SCOPE_OPTIONS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
              </select>
            </label>
            <label className="space-y-1 text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
              <span>Existing record handling</span>
              <select
                value={conflictMode}
                onChange={(e) => setConflictMode(e.target.value as ConflictMode)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px] text-[var(--ism-text)]"
              >
                <option value="CREATE_ONLY">Create new only (safest default)</option>
                <option value="CREATE_AND_UPDATE">Create new &amp; update matching codes</option>
              </select>
            </label>
          </div>

          <div
            onClick={() => fileRef.current?.click()}
            className="flex flex-col items-center justify-center rounded-xl border border-dashed border-[var(--ism-border-strong)] bg-[var(--ism-surface-muted)]/35 p-6 text-center cursor-pointer hover:border-[var(--ism-primary)] transition-colors"
          >
            <Upload className="h-5 w-5 text-[var(--ism-primary-text)]" />
            <p className="mt-2 text-[13.5px] font-medium text-[var(--ism-text)]">
              {selectedFile ? selectedFile.name : "Click to select an .xlsx workbook"}
            </p>
            <p className="mt-0.5 text-[11.5px] text-[var(--ism-text-muted)]">
              Maximum 5 MB · Plain .xlsx values only (no macros, encryption, or formulas)
            </p>
            <input
              ref={fileRef}
              type="file"
              accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
              className="hidden"
              onChange={(e) => {
                setSelectedFile(e.target.files?.[0] ?? null);
                setBatch(null);
                setCommitResult(null);
              }}
            />
          </div>

          <div className="flex justify-end">
            <Button
              disabled={!selectedFile || previewMut.isPending}
              loading={previewMut.isPending}
              onClick={() => previewMut.mutate()}
            >
              Validate &amp; preview <ArrowRight className="h-4 w-4" />
            </Button>
          </div>
        </Card>
      </div>

      {/* Step 3 & 4: Preview, Issues & Confirm */}
      {batch && (
        <Card className="p-5 space-y-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-[16px] font-semibold text-[var(--ism-text)]">Preview: {batch.fileName}</h2>
              <Badge tone={batch.status === "COMMITTED" || batch.status === "VALIDATED" ? "success" : "danger"}>
                {batch.status}
              </Badge>
            </div>
            <div className="flex flex-wrap gap-2">
              {batch.errors.length > 0 && (
                <Button variant="outline" size="sm" loading={busyDownload === "errors"} onClick={() => void handleDownload("errors")}>
                  <Download className="h-3.5 w-3.5" /> Download error workbook
                </Button>
              )}
              {batch.status === "VALIDATED" && !commitResult && (
                <Button size="sm" loading={commitMut.isPending} onClick={() => commitMut.mutate()}>
                  <CheckCircle2 className="h-4 w-4" /> Confirm &amp; import
                </Button>
              )}
            </div>
          </div>

          <div className="grid grid-cols-2 gap-3 sm:grid-cols-6">
            {[
              { label: "To create", val: batch.summary.toCreate, cls: "text-[var(--ism-success)]" },
              { label: "To update", val: batch.summary.toUpdate, cls: "text-[var(--ism-primary-text)]" },
              { label: "Unchanged", val: batch.summary.unchanged, cls: "text-[var(--ism-text-secondary)]" },
              { label: "Conflicts", val: batch.summary.conflicts, cls: batch.summary.conflicts > 0 ? "text-[var(--ism-warning)]" : "" },
              { label: "Warnings", val: batch.summary.warnings, cls: batch.summary.warnings > 0 ? "text-[var(--ism-warning)]" : "" },
              { label: "Errors", val: batch.summary.errors, cls: batch.summary.errors > 0 ? "text-[var(--ism-danger)]" : "" },
            ].map((k) => (
              <div key={k.label} className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[11px] text-[var(--ism-text-muted)]">{k.label}</p>
                <p className={cn("text-[20px] font-semibold tabular-nums", k.cls)}>{formatNumber(k.val)}</p>
              </div>
            ))}
          </div>

          {proposals.length > 0 && batch.status !== "COMMITTED" && (
            <ColumnMappingPanel
              proposals={proposals}
              busy={remapMut.isPending}
              onApply={(overrides) => remapMut.mutate(overrides)}
            />
          )}

          {batch.errors.length > 0 && (
            <div className="space-y-3">
              <div className="flex items-center justify-between gap-2">
                <h3 className="text-[14px] font-semibold text-[var(--ism-text)]">Validation details ({filteredIssues.length})</h3>
                <select
                  value={errorFilter}
                  onChange={(e) => setErrorFilter(e.target.value as "ALL" | "ERROR" | "WARNING")}
                  className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
                >
                  <option value="ALL">All issues</option>
                  <option value="ERROR">Blocking errors only</option>
                  <option value="WARNING">Warnings only</option>
                </select>
              </div>
              <div className="max-h-72 overflow-auto rounded-lg border border-[var(--ism-border)]">
                <table className="w-full text-left text-[12px]">
                  <thead className="sticky top-0 bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                    <tr>
                      <th className="px-3 py-2">Sheet</th>
                      <th className="px-2 py-2">Row</th>
                      <th className="px-2 py-2">Column</th>
                      <th className="px-2 py-2">Value</th>
                      <th className="px-2 py-2">Issue</th>
                      <th className="px-3 py-2">Suggested fix</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[var(--ism-border)]">
                    {filteredIssues.slice(0, 100).map((it, idx) => (
                      <tr key={`${it.sheet}-${it.rowNumber}-${idx}`}>
                        <td className="px-3 py-2 font-medium">{it.sheet}</td>
                        <td className="px-2 py-2 tabular-nums">{it.rowNumber || "—"}</td>
                        <td className="px-2 py-2">{it.column}</td>
                        <td className="px-2 py-2 font-mono text-[11px]">{it.rejectedValue || "—"}</td>
                        <td className="px-2 py-2">
                          <Badge tone={it.severity === "ERROR" ? "danger" : "warning"} className="mr-1 text-[10px]">
                            {it.severity}
                          </Badge>
                          {it.message}
                        </td>
                        <td className="px-3 py-2 text-[var(--ism-text-secondary)]">{it.suggestedFix}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {commitResult && (
            <div className="rounded-xl border border-[var(--ism-success-border)] bg-[var(--ism-success-bg)] p-4 flex flex-wrap items-center justify-between gap-3">
              <div>
                <p className="text-[14px] font-semibold text-[var(--ism-success)]">
                  Import complete — {formatNumber(commitResult.createdCount)} created, {formatNumber(commitResult.updatedCount)} updated, {formatNumber(commitResult.skippedCount)} skipped
                </p>
                <p className="text-[12px] text-[var(--ism-text-secondary)]">
                  Updated school settings v{commitResult.resultingConfigRevision}. Principal credentials remain untouched.
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                <Link to="/app/dashboard"><Button variant="outline" size="sm">Dashboard</Button></Link>
                <Link to="/app/assignments"><Button variant="outline" size="sm">Assignments</Button></Link>
                <Link to="/app/generate"><Button size="sm">Generate timetable</Button></Link>
              </div>
            </div>
          )}
        </Card>
      )}

      {/* Recent Import History */}
      {(recentQuery.data ?? []).length > 0 && (
        <Card className="p-5 space-y-3">
          <h2 className="text-[15px] font-semibold text-[var(--ism-text)]">Recent imports</h2>
          <div className="divide-y divide-[var(--ism-border)] text-[12.5px]">
            {(recentQuery.data ?? []).map((b) => (
              <div key={b.id} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
                <div>
                  <span className="font-medium text-[var(--ism-text)]">{b.fileName}</span>
                  <span className="ml-2 text-[var(--ism-text-muted)]">{b.scope} · {new Date(b.createdAt).toLocaleString()}</span>
                </div>
                <Badge tone={b.status === "COMMITTED" ? "success" : b.status === "VALIDATED" ? "brand" : "danger"}>
                  {b.status}
                </Badge>
              </div>
            ))}
          </div>
        </Card>
      )}
    </div>
  );
}
