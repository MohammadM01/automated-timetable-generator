import { useEffect, useState } from "react";
import { AlertTriangle, ArrowRightLeft, Trash2 } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import type { DeletionPreviewResponse } from "./dataManagementApi";

function labelOf(k: string) {
  return k.replace(/_/g, " ").replace(/\b\w/g, (m) => m.toUpperCase());
}

export function RecordDeleteDialog({
  open,
  preview,
  loading,
  submitting,
  error,
  onClose,
  onDeactivate,
  onConfirmDelete,
  onConfirmReassign,
}: {
  open: boolean;
  preview: DeletionPreviewResponse | null;
  loading: boolean;
  submitting: boolean;
  error: string | null;
  onClose: () => void;
  onDeactivate?: () => void;
  onConfirmDelete: (cascade: boolean) => void;
  onConfirmReassign?: (reassignments: Array<{ assignmentId: string; targetTeacherId: string }>, deleteAfter: boolean) => void;
}) {
  const [cascade, setCascade] = useState(false);
  const [mode, setMode] = useState<"delete" | "reassign">("delete");
  const [targets, setTargets] = useState<Record<string, string>>({});
  const [deleteAfter, setDeleteAfter] = useState(true);

  useEffect(() => {
    if (open) {
      setCascade(false);
      setMode("delete");
      setTargets({});
      setDeleteAfter(true);
    }
  }, [open, preview?.entityId]);

  const nonZeroDeps = preview ? Object.entries(preview.dependencies).filter(([, v]) => v > 0) : [];
  const allAssigned =
    preview && preview.assignments.length > 0
      ? preview.assignments.every((a) => Boolean(targets[a.assignmentId]))
      : false;

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={preview ? `Delete ${preview.displayLabel}?` : "Checking dependencies…"}
      description="Review related records before taking action. Historical published timetables remain preserved."
      maxWidthClass="max-w-lg"
    >
      {loading || !preview ? (
        <p className="py-6 text-center text-[13px] text-[var(--ism-text-secondary)]">Checking related records…</p>
      ) : (
        <div className="space-y-4 text-[13px]">
          {error && (
            <div role="alert" className="rounded-lg border border-red-300 bg-red-50 p-3 text-[12.5px] text-red-900 dark:border-red-800 dark:bg-red-950/40 dark:text-red-200">
              {error}
            </div>
          )}

          {preview.warnings.length > 0 && (
            <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-[12.5px] text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/35 dark:text-amber-200 space-y-1">
              {preview.warnings.map((w) => (
                <p key={w}>• {w}</p>
              ))}
            </div>
          )}

          {preview.blockers.length > 0 && (
            <div className="rounded-lg border border-red-200 bg-red-50/70 p-3 text-[12.5px] text-red-900 dark:border-red-900/60 dark:bg-red-950/35 dark:text-red-200">
              <div className="flex items-center gap-1.5 font-semibold">
                <AlertTriangle className="h-4 w-4" /> Dependent records found
              </div>
              <ul className="mt-1 list-disc pl-5 space-y-0.5">
                {preview.blockers.map((b) => (
                  <li key={b}>{b}</li>
                ))}
              </ul>
            </div>
          )}

          {nonZeroDeps.length > 0 ? (
            <div className="grid grid-cols-2 gap-2">
              {nonZeroDeps.map(([k, v]) => (
                <div key={k} className="flex items-center justify-between rounded border border-[var(--ism-border)] px-2.5 py-1.5 text-[12px]">
                  <span className="text-[var(--ism-text-secondary)]">{labelOf(k)}</span>
                  <span className="font-semibold tabular-nums text-[var(--ism-text)]">{v}</span>
                </div>
              ))}
            </div>
          ) : (
            <p className="text-[12.5px] text-emerald-700 dark:text-emerald-300">
              No blocking dependencies found. This record can be permanently removed safely.
            </p>
          )}

          {preview.entityType === "teacher" && preview.assignments.length > 0 && onConfirmReassign && (
            <div className="flex gap-2 border-t border-[var(--ism-border)] pt-3">
              <Button size="sm" variant={mode === "reassign" ? "primary" : "secondary"} onClick={() => setMode("reassign")}>
                <ArrowRightLeft className="h-3.5 w-3.5" /> Reassign responsibilities
              </Button>
              <Button size="sm" variant={mode === "delete" ? "danger" : "secondary"} onClick={() => setMode("delete")}>
                <Trash2 className="h-3.5 w-3.5" /> Delete directly
              </Button>
            </div>
          )}

          {mode === "reassign" && preview.assignments.length > 0 && (
            <div className="space-y-2.5 max-h-60 overflow-y-auto pr-1">
              {preview.assignments.map((a) => {
                const eligible = preview.eligibleReplacements.filter((r) =>
                  r.eligibleSubjectIds.includes(a.subjectId)
                );
                return (
                  <div key={a.assignmentId} className="rounded-lg border border-[var(--ism-border)] p-2.5">
                    <div className="flex items-center justify-between text-[12.5px]">
                      <span className="font-semibold text-[var(--ism-text)]">
                        {a.classLabel} — {a.subjectName} ({a.subjectCode})
                      </span>
                      <span className="text-[var(--ism-text-muted)] tabular-nums">{a.weeklyPeriods} p/wk</span>
                    </div>
                    <select
                      aria-label={`Replacement teacher for ${a.classLabel} ${a.subjectName}`}
                      value={targets[a.assignmentId] ?? ""}
                      onChange={(e) => setTargets((prev) => ({ ...prev, [a.assignmentId]: e.target.value }))}
                      className="mt-1.5 h-8.5 w-full rounded-md border border-[var(--ism-border-strong)] bg-[var(--ism-surface)] px-2 text-[12.5px] text-[var(--ism-text)]"
                    >
                      <option value="">Select eligible replacement…</option>
                      {eligible.map((r) => (
                        <option key={r.teacherId} value={r.teacherId}>
                          {r.displayName} ({r.teacherCode}) — {r.currentWeeklyPeriods}
                          {r.maxWeeklyPeriods != null ? `/${r.maxWeeklyPeriods}` : ""} p/wk
                        </option>
                      ))}
                    </select>
                  </div>
                );
              })}
              <label className="flex items-center gap-2 text-[12.5px] text-[var(--ism-text-secondary)] cursor-pointer">
                <input type="checkbox" checked={deleteAfter} onChange={(e) => setDeleteAfter(e.target.checked)} className="h-4 w-4 accent-red-600" />
                Delete teacher profile after reassigning all listed assignments
              </label>
            </div>
          )}

          {mode === "delete" && !preview.canDeleteDirectly && preview.canDeleteWithCascade && (
            <label className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50/50 p-3 text-[12.5px] text-red-900 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-200 cursor-pointer">
              <input
                type="checkbox"
                checked={cascade}
                onChange={(e) => setCascade(e.target.checked)}
                className="mt-0.5 h-4 w-4 accent-red-600"
              />
              <span>
                Also permanently remove the dependent records listed above. Unrelated curriculum and historical published timetables are preserved.
              </span>
            </label>
          )}
        </div>
      )}
      <div className="mt-5 flex flex-wrap justify-end gap-2 border-t border-[var(--ism-border)] pt-4">
        <Button variant="secondary" onClick={onClose}>
          Cancel
        </Button>
        {onDeactivate && preview && (
          <Button variant="secondary" onClick={onDeactivate} disabled={submitting}>
            Deactivate instead
          </Button>
        )}
        {mode === "reassign" && onConfirmReassign && preview ? (
          <Button
            disabled={!allAssigned || submitting}
            loading={submitting}
            onClick={() =>
              onConfirmReassign(
                preview.assignments.map((a) => ({
                  assignmentId: a.assignmentId,
                  targetTeacherId: targets[a.assignmentId],
                })),
                deleteAfter
              )
            }
          >
            <ArrowRightLeft className="h-4 w-4" />
            {deleteAfter ? "Reassign & delete" : "Reassign only"}
          </Button>
        ) : (
          <Button
            variant="danger"
            disabled={!preview || (!preview.canDeleteDirectly && !cascade) || submitting}
            loading={submitting}
            onClick={() => onConfirmDelete(cascade)}
          >
            <Trash2 className="h-4 w-4" />
            Delete permanently
          </Button>
        )}
      </div>
    </Dialog>
  );
}
