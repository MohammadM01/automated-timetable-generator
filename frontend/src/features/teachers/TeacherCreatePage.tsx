import { useEffect, useMemo, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { AlertCircle, ArrowLeft, CheckCircle2, Plus, Trash2, UserPlus, Users } from "lucide-react";
import { Badge, Card } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Field, Input } from "../../components/ui/Input";
import { useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import { useAuth } from "../auth/AuthProvider";
import type { EmploymentType } from "../../types/api";
import { teachersApi } from "./teachersApi";

interface BulkRow {
  key: number;
  displayName: string;
  teacherCode: string;
  employmentType: EmploymentType;
  status: "pending" | "created" | "failed";
  error?: string;
}

export function findDuplicateDraftCodes(rows: Array<{ teacherCode: string }>): Set<string> {
  const counts = new Map<string, number>();
  for (const r of rows) {
    const norm = r.teacherCode.trim().toUpperCase();
    if (!norm) continue;
    counts.set(norm, (counts.get(norm) ?? 0) + 1);
  }
  const dups = new Set<string>();
  for (const [k, c] of counts) {
    if (c > 1) dups.add(k);
  }
  return dups;
}

let nextKey = 1;
function makeRow(): BulkRow {
  return { key: nextKey++, displayName: "", teacherCode: "", employmentType: "FULL_TIME", status: "pending" };
}

export default function TeacherCreatePage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const { notify } = useToast();

  const [mode, setMode] = useState<"single" | "bulk">("single");

  // Single create
  const [displayName, setDisplayName] = useState("");
  const [teacherCode, setTeacherCode] = useState("");
  const [employmentType, setEmploymentType] = useState<EmploymentType>("FULL_TIME");
  const [singleError, setSingleError] = useState<string | null>(null);
  const [addAnother, setAddAnother] = useState(false);

  // Bulk fast entry
  const [rows, setRows] = useState<BulkRow[]>([makeRow(), makeRow(), makeRow()]);
  const [submittingBulk, setSubmittingBulk] = useState(false);
  const [bulkSummary, setBulkSummary] = useState<{ created: number; failed: number } | null>(null);

  const hasUnsaved = mode === "single"
    ? Boolean(displayName.trim() || teacherCode.trim())
    : rows.some((r) => r.status !== "created" && (r.displayName.trim() || r.teacherCode.trim()));

  useEffect(() => {
    if (!hasUnsaved) return undefined;
    const handler = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = "";
    };
    window.addEventListener("beforeunload", handler);
    return () => window.removeEventListener("beforeunload", handler);
  }, [hasUnsaved]);

  const createSingleMut = useMutation({
    mutationFn: () => {
      if (!displayName.trim()) throw new Error("Teacher name is required.");
      return teachersApi.createTeacher({
        displayName: displayName.trim(),
        teacherCode: teacherCode.trim() || null,
        employmentType,
      });
    },
    onSuccess: (res) => {
      setSingleError(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({ tone: "success", title: `${res.data.displayName} added` });
      if (addAnother) {
        setDisplayName("");
        setTeacherCode("");
      } else {
        navigate(`/app/teachers/${res.data.id}`);
      }
    },
    onError: (err) => {
      setSingleError(
        err instanceof ApiClientError || err instanceof Error
          ? err.message
          : "Could not create teacher."
      );
    },
  });

  const duplicateCodes = useMemo(
    () => findDuplicateDraftCodes(rows.filter((r) => r.status !== "created")),
    [rows]
  );

  async function submitBulkRows() {
    const activeRows = rows.filter((r) => r.status !== "created" && r.displayName.trim());
    if (activeRows.length === 0) return;
    if (duplicateCodes.size > 0) {
      notify({
        tone: "danger",
        title: "Duplicate codes in draft",
        description: `Resolve duplicate code(s): ${[...duplicateCodes].join(", ")}`,
      });
      return;
    }

    setSubmittingBulk(true);
    setBulkSummary(null);
    let createdCount = 0;
    let failedCount = 0;

    // Bounded sequential submission — honest partial outcome reporting, never rolls back successes!
    for (const row of activeRows) {
      try {
        await teachersApi.createTeacher({
          displayName: row.displayName.trim(),
          teacherCode: row.teacherCode.trim() || null,
          employmentType: row.employmentType,
        });
        createdCount++;
        setRows((prev) =>
          prev.map((r) => (r.key === row.key ? { ...r, status: "created", error: undefined } : r))
        );
      } catch (err) {
        failedCount++;
        const msg = err instanceof ApiClientError ? err.message : "Failed to save row.";
        setRows((prev) =>
          prev.map((r) => (r.key === row.key ? { ...r, status: "failed", error: msg } : r))
        );
      }
    }

    setSubmittingBulk(false);
    setBulkSummary({ created: createdCount, failed: failedCount });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
    notify({
      tone: failedCount === 0 ? "success" : "danger",
      title: `Created ${createdCount} teacher(s)`,
      description: failedCount > 0 ? `${failedCount} row(s) failed and were kept for correction.` : undefined,
    });
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <Link
            to="/app/teachers"
            className="inline-flex items-center gap-1.5 text-[13px] font-medium text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
          >
            <ArrowLeft className="h-3.5 w-3.5" /> Back to teachers
          </Link>
          <h1 className="mt-1.5 text-[26px] sm:text-[30px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
            Add teachers
          </h1>
        </div>

        <div className="inline-flex rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] p-1">
          <button
            type="button"
            onClick={() => setMode("single")}
            className={cn(
              "inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer transition-colors",
              mode === "single"
                ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                : "text-[var(--ism-text-secondary)]"
            )}
          >
            <UserPlus className="h-3.5 w-3.5" /> Single teacher
          </button>
          <button
            type="button"
            onClick={() => setMode("bulk")}
            className={cn(
              "inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer transition-colors",
              mode === "bulk"
                ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                : "text-[var(--ism-text-secondary)]"
            )}
          >
            <Users className="h-3.5 w-3.5" /> Multi-row entry
          </button>
        </div>
      </div>

      {mode === "single" ? (
        <Card className="max-w-xl p-5 sm:p-6">
          <form
            className="space-y-4"
            onSubmit={(e) => {
              e.preventDefault();
              createSingleMut.mutate();
            }}
          >
            {singleError && (
              <div role="alert" className="flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
                <span>{singleError}</span>
              </div>
            )}
            <Field label="Display name" htmlFor="tc-name" required hint="Supports Unicode names up to 120 characters.">
              <Input
                id="tc-name"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                maxLength={120}
                placeholder="e.g., Dr. Ananya Kulkarni"
              />
            </Field>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field label="Teacher code (optional)" htmlFor="tc-code" hint="Must be unique within your school.">
                <Input
                  id="tc-code"
                  value={teacherCode}
                  onChange={(e) => setTeacherCode(e.target.value)}
                  maxLength={32}
                  placeholder="e.g., T-001"
                />
              </Field>
              <Field label="Employment type" htmlFor="tc-emp" required>
                <select
                  id="tc-emp"
                  value={employmentType}
                  onChange={(e) => setEmploymentType(e.target.value as EmploymentType)}
                  className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
                >
                  <option value="FULL_TIME">Full-time</option>
                  <option value="PART_TIME">Part-time</option>
                  <option value="VISITING">Visiting</option>
                </select>
              </Field>
            </div>
            <div className="flex flex-wrap items-center gap-2 pt-2">
              <Button
                type="submit"
                variant="primary"
                size="sm"
                loading={createSingleMut.isPending}
                onClick={() => setAddAnother(false)}
              >
                Save &amp; configure
              </Button>
              <Button
                type="submit"
                variant="outline"
                size="sm"
                loading={createSingleMut.isPending}
                onClick={() => setAddAnother(true)}
              >
                Save &amp; add another
              </Button>
            </div>
          </form>
        </Card>
      ) : (
        <Card className="p-5 sm:p-6 space-y-4">
          <div>
            <h2 className="text-[16px] font-semibold">Fast multi-row teacher entry</h2>
            <p className="mt-0.5 text-[13px] text-[var(--ism-text-secondary)]">
              Rows are saved sequentially so any failure never discards previously created teachers.
            </p>
          </div>

          {bulkSummary && (
            <div
              role="status"
              className={cn(
                "rounded-lg border p-3 text-[13px]",
                bulkSummary.failed > 0
                  ? "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)]"
                  : "border-[var(--ism-success-border)] bg-[var(--ism-success-bg)]"
              )}
            >
              Submitted batch: <strong>{bulkSummary.created} created</strong>,{" "}
              <strong>{bulkSummary.failed} failed</strong>.
              {bulkSummary.failed > 0 && " Fix the highlighted rows and resubmit."}
            </div>
          )}

          {duplicateCodes.size > 0 && (
            <div role="alert" className="rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
              Duplicate teacher code(s) in draft: <strong>{[...duplicateCodes].join(", ")}</strong>
            </div>
          )}

          <div className="space-y-2.5">
            {rows.map((row, idx) => {
              const codeNorm = row.teacherCode.trim().toUpperCase();
              const isDup = row.status !== "created" && Boolean(codeNorm && duplicateCodes.has(codeNorm));
              return (
                <div
                  key={row.key}
                  className={cn(
                    "grid gap-2.5 rounded-xl border p-3 sm:grid-cols-[1.5fr_140px_145px_auto] sm:items-center",
                    row.status === "created" && "border-[var(--ism-success-border)] bg-[var(--ism-success-bg)]/40",
                    (row.status === "failed" || isDup) && "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)]/40",
                    row.status === "pending" && !isDup && "border-[var(--ism-border)]"
                  )}
                >
                  <div>
                    <Input
                      aria-label={`Row ${idx + 1} name`}
                      placeholder="Full display name"
                      disabled={row.status === "created" || submittingBulk}
                      value={row.displayName}
                      onChange={(e) =>
                        setRows((prev) =>
                          prev.map((r) => (r.key === row.key ? { ...r, displayName: e.target.value, status: "pending", error: undefined } : r))
                        )
                      }
                      className="h-9 text-[13px]"
                    />
                    {row.error && <p className="mt-1 text-[12px] text-[var(--ism-danger)]">{row.error}</p>}
                  </div>
                  <Input
                    aria-label={`Row ${idx + 1} code`}
                    placeholder="Code (opt.)"
                    hasError={isDup}
                    disabled={row.status === "created" || submittingBulk}
                    value={row.teacherCode}
                    onChange={(e) =>
                      setRows((prev) =>
                        prev.map((r) => (r.key === row.key ? { ...r, teacherCode: e.target.value, status: "pending", error: undefined } : r))
                      )
                    }
                    className="h-9 text-[13px]"
                  />
                  <select
                    aria-label={`Row ${idx + 1} employment type`}
                    disabled={row.status === "created" || submittingBulk}
                    value={row.employmentType}
                    onChange={(e) =>
                      setRows((prev) =>
                        prev.map((r) => (r.key === row.key ? { ...r, employmentType: e.target.value as EmploymentType } : r))
                      )
                    }
                    className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[13px]"
                  >
                    <option value="FULL_TIME">Full-time</option>
                    <option value="PART_TIME">Part-time</option>
                    <option value="VISITING">Visiting</option>
                  </select>
                  <div className="flex items-center justify-end gap-2">
                    {row.status === "created" ? (
                      <Badge tone="success"><CheckCircle2 className="h-3 w-3" /> Saved</Badge>
                    ) : (
                      <Button
                        variant="ghost"
                        size="icon"
                        disabled={submittingBulk || rows.length === 1}
                        aria-label={`Remove row ${idx + 1}`}
                        onClick={() => setRows((prev) => prev.filter((r) => r.key !== row.key))}
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </Button>
                    )}
                  </div>
                </div>
              );
            })}
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 pt-2">
            <Button
              variant="outline"
              size="sm"
              disabled={submittingBulk}
              onClick={() => setRows((prev) => [...prev, makeRow()])}
            >
              <Plus className="h-3.5 w-3.5" /> Add row
            </Button>
            <Button
              variant="primary"
              size="sm"
              loading={submittingBulk}
              disabled={duplicateCodes.size > 0 || !rows.some((r) => r.status !== "created" && r.displayName.trim())}
              onClick={() => void submitBulkRows()}
            >
              Create teachers
            </Button>
          </div>
        </Card>
      )}
    </div>
  );
}
