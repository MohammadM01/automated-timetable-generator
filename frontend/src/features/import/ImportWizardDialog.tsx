import { useMemo, useRef, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  AlertCircle,
  CheckCircle2,
  Download,
  FileSpreadsheet,
  Upload,
} from "lucide-react";
import { Badge } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field } from "../../components/ui/Input";
import { useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import {
  type ConflictMode,
  importApi,
  type ImportCommitResult,
  type ImportPreviewResponse,
  type ImportScope,
} from "./importApi";

const STEP_LABELS = ["Select file", "Match columns", "Preview", "Confirm", "Done"];

const CONFLICT_OPTIONS: { value: ConflictMode; label: string; hint: string }[] = [
  { value: "CREATE_ONLY", label: "Add new records only", hint: "Existing records are skipped and kept safe." },
  { value: "UPDATE_ONLY", label: "Update matching records only", hint: "New rows are skipped; only matching codes are updated." },
  { value: "CREATE_AND_UPDATE", label: "Add new and update existing", hint: "Creates new rows and updates matching codes." },
];

export interface ImportWizardDialogProps {
  open: boolean;
  onClose: () => void;
  scope: ImportScope;
  title: string;
  description: string;
  schoolId: string;
  academicYearId?: string;
  requiresAcademicYear?: boolean;
  onImported?: (result: ImportCommitResult) => void;
}

export function ImportWizardDialog({
  open,
  onClose,
  scope,
  title,
  description,
  schoolId,
  academicYearId,
  requiresAcademicYear = false,
  onImported,
}: ImportWizardDialogProps) {
  const qc = useQueryClient();
  const { notify } = useToast();
  const fileRef = useRef<HTMLInputElement | null>(null);

  const [step, setStep] = useState<1 | 2 | 3 | 4 | 5>(1);
  const [file, setFile] = useState<File | null>(null);
  const [dragOver, setDragOver] = useState(false);
  const [conflictMode, setConflictMode] = useState<ConflictMode>("CREATE_ONLY");
  const [headerRow, setHeaderRow] = useState(1);
  const [autoGenerateCodes, setAutoGenerateCodes] = useState(false);
  const [preview, setPreview] = useState<ImportPreviewResponse | null>(null);
  const [mappingDraft, setMappingDraft] = useState<Record<string, Record<string, string>>>({});
  const [commitResult, setCommitResult] = useState<ImportCommitResult | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const yearBlocked = requiresAcademicYear && !academicYearId;

  const resetAndClose = () => {
    setStep(1);
    setFile(null);
    setPreview(null);
    setMappingDraft({});
    setCommitResult(null);
    setErrorMsg(null);
    onClose();
  };

  const initMapping = (res: ImportPreviewResponse) => {
    const next: Record<string, Record<string, string>> = {};
    for (const p of res.mappingProposals) {
      next[p.sheetType] = { ...p.mappedFields };
    }
    setMappingDraft(next);
  };

  const uploadMut = useMutation({
    mutationFn: () => {
      if (!file) throw new Error("Choose an Excel (.xlsx) file first.");
      return importApi.uploadPreview({
        file,
        academicYearId: academicYearId || undefined,
        scope,
        conflictMode,
        headerRow,
        autoGenerateCodes: scope === "TEACHERS" ? autoGenerateCodes : false,
      });
    },
    onSuccess: (res) => {
      setErrorMsg(null);
      setPreview(res);
      initMapping(res);
      if (res.batch.status === "NEEDS_MAPPING") {
        setStep(2);
      } else {
        setStep(3);
      }
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not read workbook."),
  });

  const remapMut = useMutation({
    mutationFn: () =>
      importApi.remapBatch(preview!.batch.id, {
        conflictMode,
        mappingOverrides: mappingDraft,
      }),
    onSuccess: (res) => {
      setErrorMsg(null);
      setPreview(res);
      initMapping(res);
      setStep(res.batch.status === "NEEDS_MAPPING" ? 2 : 3);
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not validate column mapping."),
  });

  const commitMut = useMutation({
    mutationFn: () =>
      importApi.commitBatch(
        preview!.batch.id,
        { conflictMode, expectedConfigRevision: preview!.batch.baseConfigRevision },
        `wiz-${preview!.batch.id}-${preview!.batch.baseConfigRevision}`
      ),
    onSuccess: (res) => {
      setErrorMsg(null);
      setCommitResult(res);
      setStep(5);
      // Refresh all dependent queries across the workspace
      void qc.invalidateQueries({ queryKey: ["school", schoolId] });
      void qc.invalidateQueries({ queryKey: ["imports", schoolId] });
      notify({
        tone: "success",
        title: `Imported ${res.createdCount} added, ${res.updatedCount} updated`,
      });
      onImported?.(res);
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not complete import."),
  });

  const duplicateErrors = useMemo(() => {
    const out: Record<string, string[]> = {};
    for (const p of preview?.mappingProposals ?? []) {
      const seen = new Set<string>();
      const dups: string[] = [];
      for (const hdr of Object.values(mappingDraft[p.sheetType] ?? {})) {
        if (!hdr) continue;
        if (seen.has(hdr) && !dups.includes(hdr)) dups.push(hdr);
        seen.add(hdr);
      }
      if (dups.length > 0) out[p.sheetType] = dups;
    }
    return out;
  }, [preview, mappingDraft]);

  const hasDuplicateMappings = Object.keys(duplicateErrors).length > 0;
  const canCommit = preview?.batch.status === "VALIDATED";
  const summary = preview?.batch.summary;
  const issues = preview?.batch.errors ?? [];
  const blockingIssues = issues.filter((i) => i.severity === "ERROR");

  return (
    <Dialog open={open} onClose={resetAndClose} title={title} description={description} maxWidthClass="max-w-3xl">
      {/* Progress indicator */}
      <ol className="mb-5 flex flex-wrap items-center gap-2 text-[12px]" aria-label="Import progress">
        {STEP_LABELS.map((label, i) => {
          const idx = (i + 1) as 1 | 2 | 3 | 4 | 5;
          const active = step === idx;
          const done = step > idx;
          return (
            <li
              key={label}
              className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 font-medium ${
                active
                  ? "bg-[var(--ism-primary)] text-white"
                  : done
                  ? "bg-emerald-100 text-emerald-800 dark:bg-emerald-950/50 dark:text-emerald-300"
                  : "bg-[var(--ism-surface-muted)] text-[var(--ism-text-muted)]"
              }`}
            >
              <span>{idx}.</span>
              <span>{label}</span>
            </li>
          );
        })}
      </ol>

      {errorMsg && (
        <div role="alert" className="mb-4 flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
          <span>{errorMsg}</span>
        </div>
      )}

      {yearBlocked && (
        <div role="alert" className="mb-4 flex items-start gap-2 rounded-lg border border-amber-300 bg-amber-50 p-3 text-[13px] text-amber-900 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
          <span>Create and select an academic year in School settings before importing this data.</span>
        </div>
      )}

      {/* Step 1 — Select file */}
      {step === 1 && (
        <div className="space-y-4">
          <div className="flex flex-wrap gap-2">
            <Button type="button" variant="outline" size="sm" onClick={() => void importApi.downloadModuleTemplate(scope, false)}>
              <Download className="h-3.5 w-3.5" /> Download blank template
            </Button>
            <Button type="button" variant="outline" size="sm" onClick={() => void importApi.downloadModuleTemplate(scope, true)}>
              <Download className="h-3.5 w-3.5" /> Download sample template
            </Button>
          </div>

          <div
            onDragOver={(e) => { e.preventDefault(); setDragOver(true); }}
            onDragLeave={() => setDragOver(false)}
            onDrop={(e) => {
              e.preventDefault();
              setDragOver(false);
              const f = e.dataTransfer.files?.[0];
              if (f) { setFile(f); setErrorMsg(null); }
            }}
            className={`flex flex-col items-center justify-center rounded-xl border-2 border-dashed p-7 text-center transition ${
              dragOver
                ? "border-[var(--ism-primary)] bg-[var(--ism-primary)]/5"
                : "border-[var(--ism-border-strong)] bg-[var(--ism-bg)]/50"
            }`}
          >
            <FileSpreadsheet className="h-9 w-9 text-[var(--ism-primary)]" />
            <p className="mt-2 text-[14px] font-medium text-[var(--ism-text)]">
              {file ? file.name : "Drag and drop your Excel (.xlsx) file here"}
            </p>
            <p className="mt-1 text-[12.5px] text-[var(--ism-text-secondary)]">
              {file ? `${(file.size / 1024).toFixed(1)} KB selected` : "Use our template or your school's existing spreadsheet."}
            </p>
            <input
              ref={fileRef}
              type="file"
              accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
              className="hidden"
              onChange={(e) => {
                const f = e.target.files?.[0] ?? null;
                setFile(f);
                setErrorMsg(null);
              }}
            />
            <Button type="button" variant="outline" size="sm" className="mt-3" onClick={() => fileRef.current?.click()}>
              <Upload className="h-3.5 w-3.5" /> Browse files
            </Button>
          </div>

          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Import mode" htmlFor={`wiz-mode-${scope}`}>
              <select
                id={`wiz-mode-${scope}`}
                value={conflictMode}
                onChange={(e) => setConflictMode(e.target.value as ConflictMode)}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              >
                {CONFLICT_OPTIONS.map((o) => (
                  <option key={o.value} value={o.value}>{o.label}</option>
                ))}
              </select>
            </Field>
            <Field label="Header row number" htmlFor={`wiz-hdr-${scope}`} hint="Usually row 1. Change if your file has title rows.">
              <input
                id={`wiz-hdr-${scope}`}
                type="number"
                min={1}
                max={20}
                value={headerRow}
                onChange={(e) => setHeaderRow(Math.max(1, Number(e.target.value) || 1))}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              />
            </Field>
          </div>

          {scope === "TEACHERS" && (
            <label className="flex items-start gap-2.5 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-bg)]/45 p-3 text-[13px] cursor-pointer">
              <input
                type="checkbox"
                checked={autoGenerateCodes}
                onChange={(e) => setAutoGenerateCodes(e.target.checked)}
                className="mt-0.5 h-4 w-4 accent-[var(--ism-primary)]"
              />
              <span>
                <strong className="block font-medium text-[var(--ism-text)]">Auto-generate missing teacher codes</strong>
                <span className="text-[var(--ism-text-secondary)]">
                  Assigns unique codes (e.g., T001, T002) only for rows where Teacher Code is blank.
                </span>
              </span>
            </label>
          )}

          <div className="flex justify-end gap-2">
            <Button variant="outline" size="sm" onClick={resetAndClose}>Cancel</Button>
            <Button
              variant="primary"
              size="sm"
              disabled={!file || yearBlocked}
              loading={uploadMut.isPending}
              onClick={() => uploadMut.mutate()}
            >
              Validate &amp; preview
            </Button>
          </div>
        </div>
      )}

      {/* Step 2 — Match columns */}
      {step === 2 && preview && (
        <div className="space-y-4">
          <p className="text-[13px] text-[var(--ism-text-secondary)]">
            Confirm which column from your spreadsheet matches each field. Optional columns can be left ignored.
          </p>
          <div className="max-h-80 space-y-4 overflow-y-auto pr-1">
            {preview.mappingProposals.map((prop) => {
              const specs = prop.fieldSpecs ?? [];
              const dups = duplicateErrors[prop.sheetType] ?? [];
              return (
                <div key={prop.sheetType} className="rounded-lg border border-[var(--ism-border)] p-3 space-y-2.5">
                  <div className="flex items-center justify-between gap-2">
                    <strong className="text-[13.5px] text-[var(--ism-text)]">{prop.sourceSheetName}</strong>
                    {dups.length > 0 && <Badge tone="danger">Duplicate column: {dups.join(", ")}</Badge>}
                  </div>
                  <div className="grid gap-2">
                    {specs.map((spec) => {
                      const val = mappingDraft[prop.sheetType]?.[spec.fieldKey] ?? "";
                      return (
                        <div key={spec.fieldKey} className="grid items-center gap-2 sm:grid-cols-[1fr_1.2fr]">
                          <div className="text-[12.5px]">
                            <span className="font-medium text-[var(--ism-text)]">{spec.header}</span>
                            <span className="block text-[11.5px] text-[var(--ism-text-muted)]">{spec.description}</span>
                          </div>
                          <select
                            aria-label={`Map ${spec.header}`}
                            value={val}
                            onChange={(e) => {
                              const next = e.target.value;
                              setMappingDraft((prev) => ({
                                ...prev,
                                [prop.sheetType]: { ...(prev[prop.sheetType] ?? {}), [spec.fieldKey]: next },
                              }));
                            }}
                            className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
                          >
                            <option value="">{spec.required ? "Select Excel column…" : "Ignore column"}</option>
                            {prop.sourceHeaders.filter(Boolean).map((h) => {
                              const samples = prop.sampleValuesByHeader?.[h] ?? [];
                              return (
                                <option key={h} value={h}>
                                  {h}{samples.length > 0 ? ` (e.g., ${samples[0]})` : ""}
                                </option>
                              );
                            })}
                          </select>
                        </div>
                      );
                    })}
                  </div>
                </div>
              );
            })}
          </div>
          <div className="flex flex-wrap justify-between gap-2">
            <Button variant="ghost" size="sm" onClick={() => setStep(1)}>Upload different file</Button>
            <div className="flex gap-2">
              <Button variant="outline" size="sm" onClick={resetAndClose}>Cancel</Button>
              <Button
                variant="primary"
                size="sm"
                disabled={hasDuplicateMappings}
                loading={remapMut.isPending}
                onClick={() => remapMut.mutate()}
              >
                Revalidate preview
              </Button>
            </div>
          </div>
        </div>
      )}

      {/* Step 3 — Validate & preview */}
      {step === 3 && preview && summary && (
        <div className="space-y-4">
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-5">
            {[
              ["Total rows", summary.totalRows, ""],
              ["To create", summary.toCreate, "text-emerald-700 dark:text-emerald-400"],
              ["To update", summary.toUpdate, "text-blue-700 dark:text-blue-400"],
              ["Unchanged", summary.unchanged, "text-[var(--ism-text-secondary)]"],
              ["Errors", summary.errors, summary.errors > 0 ? "text-red-700 dark:text-red-400" : ""],
            ].map(([label, count, cls]) => (
              <div key={String(label)} className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-bg)]/50 px-3 py-2">
                <span className="block text-[11.5px] text-[var(--ism-text-muted)]">{label}</span>
                <span className={`text-[18px] font-semibold tabular-nums ${cls}`}>{count}</span>
              </div>
            ))}
          </div>

          {issues.length > 0 && (
            <div className="max-h-56 overflow-auto rounded-lg border border-[var(--ism-border)]">
              <table className="w-full text-left text-[12.5px]">
                <thead className="sticky top-0 bg-[var(--ism-surface-muted)] text-[11.5px] text-[var(--ism-text-secondary)]">
                  <tr>
                    <th className="px-2.5 py-2">Row</th>
                    <th className="px-2.5 py-2">Status</th>
                    <th className="px-2.5 py-2">Message</th>
                    <th className="px-2.5 py-2">Recommended fix</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[var(--ism-border)]">
                  {issues.slice(0, 80).map((iss, idx) => (
                    <tr key={idx}>
                      <td className="px-2.5 py-1.5 tabular-nums whitespace-nowrap">{iss.rowNumber || "—"}</td>
                      <td className="px-2.5 py-1.5">
                        <Badge tone={iss.severity === "ERROR" ? "danger" : "warning"}>{iss.severity}</Badge>
                      </td>
                      <td className="px-2.5 py-1.5">{iss.message}</td>
                      <td className="px-2.5 py-1.5 text-[var(--ism-text-secondary)]">{iss.suggestedFix}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" size="sm" onClick={() => setStep(2)}>Match columns</Button>
              <Button variant="ghost" size="sm" onClick={() => setStep(1)}>Upload another file</Button>
              {issues.length > 0 && (
                <Button variant="outline" size="sm" onClick={() => void importApi.downloadErrorWorkbook(preview.batch.id)}>
                  <Download className="h-3.5 w-3.5" /> Error report (.xlsx)
                </Button>
              )}
            </div>
            <div className="flex gap-2">
              <Button variant="outline" size="sm" onClick={resetAndClose}>Cancel</Button>
              <Button
                variant="primary"
                size="sm"
                disabled={!canCommit || blockingIssues.length > 0}
                onClick={() => setStep(4)}
              >
                Continue to confirm
              </Button>
            </div>
          </div>
        </div>
      )}

      {/* Step 4 — Confirm */}
      {step === 4 && preview && summary && (
        <div className="space-y-4">
          <div className="rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/50 p-4 text-[13.5px] space-y-2">
            <p className="font-medium text-[var(--ism-text)]">Ready to apply these changes atomically:</p>
            <ul className="list-disc pl-5 text-[var(--ism-text-secondary)] space-y-1">
              <li>Create <strong>{summary.toCreate}</strong> new records</li>
              <li>Update <strong>{summary.toUpdate}</strong> existing records</li>
              <li>Leave <strong>{summary.unchanged}</strong> unchanged / skipped</li>
              <li>Records missing from your spreadsheet will <strong>not</strong> be deleted.</li>
            </ul>
          </div>
          <div className="flex justify-between gap-2">
            <Button variant="outline" size="sm" onClick={() => setStep(3)}>Back to preview</Button>
            <div className="flex gap-2">
              <Button variant="outline" size="sm" onClick={resetAndClose}>Cancel</Button>
              <Button variant="primary" size="sm" loading={commitMut.isPending} onClick={() => commitMut.mutate()}>
                Confirm import
              </Button>
            </div>
          </div>
        </div>
      )}

      {/* Step 5 — Complete */}
      {step === 5 && commitResult && (
        <div className="space-y-4 text-center py-4">
          <CheckCircle2 className="mx-auto h-11 w-11 text-emerald-600 dark:text-emerald-400" />
          <h3 className="text-[17px] font-semibold text-[var(--ism-text)]">Import complete</h3>
          <p className="text-[13.5px] text-[var(--ism-text-secondary)]">
            Created <strong>{commitResult.createdCount}</strong>, updated <strong>{commitResult.updatedCount}</strong>, skipped <strong>{commitResult.skippedCount}</strong>.
          </p>
          <div className="pt-2">
            <Button variant="primary" size="sm" onClick={resetAndClose}>Done</Button>
          </div>
        </div>
      )}
    </Dialog>
  );
}
