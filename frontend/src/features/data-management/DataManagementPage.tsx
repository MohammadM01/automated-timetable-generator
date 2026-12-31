import { useMemo, useState } from "react";
import { Link, useNavigate, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  CalendarX2,
  CheckCircle2,
  Database,
  FileSpreadsheet,
  History,
  RefreshCcw,
  ShieldAlert,
  Trash2,
  UserX,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { broadcastSchoolResetEvent, useAuth } from "../auth/AuthProvider";
import type { AppShellContext } from "../../app/layouts/AppShell";
import {
  type AccountDeletionPreviewResponse,
  dataManagementApi,
  type ResetPreviewResponse,
} from "./dataManagementApi";

function humanLabel(key: string): string {
  return key
    .replace(/_/g, " ")
    .replace(/\b\w/g, (m) => m.toUpperCase());
}

export default function DataManagementPage() {
  const { user, logout } = useAuth();
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { notify } = useToast();

  const summaryQuery = useQuery({
    queryKey: ["data-management", user?.membership.schoolId, "summary"],
    queryFn: ({ signal }) => dataManagementApi.getSummary(signal),
    enabled: Boolean(user?.membership.schoolId),
  });

  const auditQuery = useQuery({
    queryKey: ["data-management", user?.membership.schoolId, "audit-history"],
    queryFn: ({ signal }) => dataManagementApi.getAuditHistory(signal),
    enabled: Boolean(user?.membership.schoolId),
  });

  const summary = summaryQuery.data;

  // Option A controls
  const [includePublished, setIncludePublished] = useState(false);
  // Option B controls
  const [yearToReset, setYearToReset] = useState<string>("");
  const [removeAcademicYear, setRemoveAcademicYear] = useState(false);
  const resolvedYearId = yearToReset || selectedYearId || summary?.activeAcademicYearId || "";

  // Two-stage dialog state
  const [stage, setStage] = useState<"closed" | "review" | "confirm">("closed");
  const [activePreview, setActivePreview] = useState<ResetPreviewResponse | null>(null);
  const [accountPreview, setAccountPreview] = useState<AccountDeletionPreviewResponse | null>(null);
  const [currentPassword, setCurrentPassword] = useState("");
  const [typedPhrase, setTypedPhrase] = useState("");
  const [acknowledged, setAcknowledged] = useState(false);
  const [dialogError, setDialogError] = useState<string | null>(null);
  const [idempotencyKey, setIdempotencyKey] = useState("");
  const [postResetBanner, setPostResetBanner] = useState<string | null>(null);

  function closeDialog() {
    setStage("closed");
    setActivePreview(null);
    setAccountPreview(null);
    setCurrentPassword("");
    setTypedPhrase("");
    setAcknowledged(false);
    setDialogError(null);
    setIdempotencyKey("");
  }

  const previewResetMut = useMutation({
    mutationFn: dataManagementApi.previewReset,
    onSuccess: (preview) => {
      setAccountPreview(null);
      setActivePreview(preview);
      setIdempotencyKey(`dm-${crypto.randomUUID()}`);
      setCurrentPassword("");
      setTypedPhrase("");
      setAcknowledged(false);
      setDialogError(null);
      setStage("review");
    },
    onError: (err) => {
      notify({
        tone: "danger",
        title: "Could not prepare reset preview",
        description: err instanceof ApiClientError ? err.message : "Please try again.",
      });
    },
  });

  const previewAccountMut = useMutation({
    mutationFn: dataManagementApi.previewAccountDeletion,
    onSuccess: (preview) => {
      setActivePreview(null);
      setAccountPreview(preview);
      setCurrentPassword("");
      setTypedPhrase("");
      setAcknowledged(false);
      setDialogError(null);
      setStage("review");
    },
    onError: (err) => {
      notify({
        tone: "danger",
        title: "Could not prepare account deletion preview",
        description: err instanceof ApiClientError ? err.message : "Please try again.",
      });
    },
  });

  const confirmResetMut = useMutation({
    mutationFn: () => {
      if (!activePreview) throw new Error("No preview loaded");
      return dataManagementApi.confirmReset(
        {
          confirmationToken: activePreview.confirmationToken,
          currentPassword,
          typedConfirmation: typedPhrase.trim(),
          acknowledged,
        },
        idempotencyKey || `dm-${crypto.randomUUID()}`
      );
    },
    onSuccess: async (res) => {
      const schoolId = res.schoolId;
      closeDialog();
      await queryClient.cancelQueries();
      queryClient.clear();

      if (res.action === "FULL_SCHOOL_RESET") {
        setSelectedYearId(null);
        setYears([]);
        try {
          sessionStorage.clear();
          localStorage.removeItem(`ism-selected-year:${schoolId}`);
        } catch {
          // ignore storage errors
        }
        broadcastSchoolResetEvent(schoolId, res.newResetEpoch);
        notify({ tone: "success", title: "School data reset", description: res.message });
        navigate("/app/dashboard", { replace: true, state: { schoolResetSuccess: true } });
        return;
      }

      if (res.action === "ACADEMIC_YEAR_RESET" && removeAcademicYear) {
        setSelectedYearId(null);
      }
      broadcastSchoolResetEvent(schoolId, res.newResetEpoch);
      setPostResetBanner(res.message);
      notify({ tone: "success", title: "Reset completed", description: res.message });
      void summaryQuery.refetch();
      void auditQuery.refetch();
    },
    onError: (err) => {
      setDialogError(err instanceof ApiClientError ? err.message : "Reset failed. Nothing was deleted.");
    },
  });

  const confirmAccountMut = useMutation({
    mutationFn: () => {
      if (!accountPreview) throw new Error("No preview loaded");
      return dataManagementApi.confirmAccountDeletion({
        confirmationToken: accountPreview.confirmationToken,
        currentPassword,
        typedConfirmation: typedPhrase.trim(),
        acknowledged,
      });
    },
    onSuccess: async () => {
      closeDialog();
      await queryClient.cancelQueries();
      queryClient.clear();
      try {
        await logout();
      } catch {
        // Session is already invalidated server-side; force local redirect
        window.location.assign("/");
      }
    },
    onError: (err) => {
      setDialogError(err instanceof ApiClientError ? err.message : "Account deletion failed.");
    },
  });

  const phraseValid = useMemo(() => {
    const trimmed = typedPhrase.trim();
    if (activePreview) {
      return (
        trimmed === activePreview.requiredTypedPhrase ||
        trimmed.toLowerCase() === activePreview.alternateTypedPhrase.trim().toLowerCase()
      );
    }
    if (accountPreview) {
      return (
        trimmed === accountPreview.requiredTypedPhrase ||
        trimmed.toLowerCase() === accountPreview.alternateTypedPhrase.trim().toLowerCase()
      );
    }
    return false;
  }, [activePreview, accountPreview, typedPhrase]);

  const canSubmitConfirm =
    Boolean(currentPassword.trim()) && phraseValid && acknowledged && !confirmResetMut.isPending && !confirmAccountMut.isPending;

  const isAccountMode = Boolean(accountPreview);
  const currentBlocked = isAccountMode ? accountPreview?.blocked : activePreview?.blocked;
  const currentBlockers = (isAccountMode ? accountPreview?.blockers : activePreview?.blockers) ?? [];
  const currentCounts = (isAccountMode ? accountPreview?.affectedCounts : activePreview?.affectedCounts) ?? {};

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <div className="flex items-center gap-2 text-[12px] font-medium text-[var(--ism-text-muted)]">
            <Link to="/app/school-settings" className="hover:text-[var(--ism-text)] hover:underline">
              School settings
            </Link>
            <span>/</span>
            <span className="text-[var(--ism-text-secondary)]">Data management</span>
          </div>
          <h1 className="mt-1 text-[22px] font-bold tracking-tight text-[var(--ism-text)]">
            Data management
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Review your school&apos;s stored records, clear timetables, reset an academic year, or start fresh with complete isolation from other schools.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Link to="/app/reports">
            <Button variant="secondary" size="sm">
              <FileSpreadsheet className="h-4 w-4" />
              Export reports first
            </Button>
          </Link>
          <Link to="/app/import">
            <Button variant="secondary" size="sm">
              <RefreshCcw className="h-4 w-4" />
              Import Excel
            </Button>
          </Link>
        </div>
      </div>

      {postResetBanner && (
        <div
          role="status"
          className="flex items-start gap-3 rounded-xl border border-emerald-200 bg-emerald-50 p-4 text-[13.5px] text-emerald-900 dark:border-emerald-900/60 dark:bg-emerald-950/40 dark:text-emerald-200"
        >
          <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0 text-emerald-600" />
          <div className="flex-1">
            <p className="font-semibold">{postResetBanner}</p>
            <div className="mt-2 flex flex-wrap gap-2">
              <Link to="/app/import" className="text-[12.5px] font-semibold underline">
                Import school data from Excel
              </Link>
              <span>·</span>
              <Link to="/app/school-settings" className="text-[12.5px] font-semibold underline">
                Set up school manually
              </Link>
            </div>
          </div>
        </div>
      )}

      {/* School Overview Summary */}
      {summaryQuery.isLoading ? (
        <Card className="p-5">
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
            {Array.from({ length: 8 }).map((_, i) => (
              <Skeleton key={i} className="h-14 w-full" />
            ))}
          </div>
        </Card>
      ) : summaryQuery.error ? (
        <ErrorPanel
          title="Could not load data summary"
          message={summaryQuery.error instanceof ApiClientError ? summaryQuery.error.message : "Please try again."}
          correlationId={summaryQuery.error instanceof ApiClientError ? summaryQuery.error.correlationId : null}
          onRetry={() => void summaryQuery.refetch()}
        />
      ) : summary ? (
        <Card className="p-5">
          <div className="flex flex-col gap-3 border-b border-[var(--ism-border)] pb-4 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex items-center gap-3 min-w-0">
              <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]">
                <Database className="h-5 w-5" />
              </div>
              <div className="min-w-0">
                <h2 className="truncate text-[16px] font-semibold text-[var(--ism-text)]">{summary.schoolName}</h2>
                <p className="truncate text-[12.5px] text-[var(--ism-text-secondary)]">
                  Owner: <span className="font-medium text-[var(--ism-text)]">{summary.ownerEmail}</span>
                  {" · "}
                  Active year: <span className="font-medium text-[var(--ism-text)]">{summary.activeAcademicYearLabel ?? "None configured"}</span>
                </p>
              </div>
            </div>
            {summary.activeGenerationJobRunning && (
              <Badge tone="warning">Generation job running</Badge>
            )}
          </div>

          <div className="mt-4 grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-5">
            {[
              ["Teachers", summary.teachersCount],
              ["Classes", summary.classesCount],
              ["Subjects", summary.subjectsCount],
              ["Rooms", summary.roomsCount],
              ["Assignments", summary.assignmentsCount],
              ["Generated jobs", summary.generationJobsCount],
              ["Draft timetables", summary.draftTimetablesCount],
              ["Published versions", summary.publishedVersionsCount],
              ["Substitution plans", summary.substitutionPlansCount],
              ["Import batches", summary.importBatchesCount],
            ].map(([label, value]) => (
              <div
                key={label as string}
                className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 px-3.5 py-2.5"
              >
                <p className="text-[11.5px] font-medium text-[var(--ism-text-muted)]">{label}</p>
                <p className="mt-0.5 text-[20px] font-bold tabular-nums text-[var(--ism-text)]">{value}</p>
              </div>
            ))}
          </div>
          <p className="mt-3 text-[12px] text-[var(--ism-text-muted)]">
            Note: Ordinary timetable PDF and Excel exports are printable schedules, not full restorable system backups.
          </p>
        </Card>
      ) : null}

      {/* Reset Options Grid */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {/* Option A — Clear generated timetables */}
        <Card className="flex flex-col p-5">
          <div className="flex items-start gap-3">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-amber-50 text-amber-700 dark:bg-amber-950/50 dark:text-amber-300">
              <RefreshCcw className="h-4.5 w-4.5" />
            </div>
            <div>
              <h3 className="text-[15px] font-semibold text-[var(--ism-text)]">Clear generated timetables</h3>
              <p className="mt-1 text-[13px] text-[var(--ism-text-secondary)]">
                Removes generation jobs, generated alternatives, and editable drafts while keeping all teachers, classes, subjects, calendar, rooms, rules, and assignments intact.
              </p>
            </div>
          </div>

          <label className="mt-4 flex items-start gap-2.5 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 p-3 text-[12.5px] text-[var(--ism-text-secondary)] cursor-pointer">
            <input
              type="checkbox"
              checked={includePublished}
              onChange={(e) => setIncludePublished(e.target.checked)}
              className="mt-0.5 h-4 w-4 accent-red-600"
            />
            <span>
              <strong className="font-semibold text-[var(--ism-text)]">Also remove published &amp; historical versions</strong>
              <br />
              Excluded by default. Enabling this also clears substitution plans bound to those published timetables.
            </span>
          </label>

          <div className="mt-auto pt-4">
            <Button
              variant="secondary"
              disabled={!summary || previewResetMut.isPending}
              onClick={() =>
                previewResetMut.mutate({
                  action: "TIMETABLES_RESET",
                  includePublished,
                })
              }
              className="w-full sm:w-auto border-amber-300 text-amber-800 hover:bg-amber-50 dark:border-amber-800 dark:text-amber-200 dark:hover:bg-amber-950/40"
            >
              <Trash2 className="h-4 w-4" />
              Clear timetables
            </Button>
          </div>
        </Card>

        {/* Option B — Reset academic year */}
        <Card className="flex flex-col p-5">
          <div className="flex items-start gap-3">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-amber-50 text-amber-700 dark:bg-amber-950/50 dark:text-amber-300">
              <CalendarX2 className="h-4.5 w-4.5" />
            </div>
            <div>
              <h3 className="text-[15px] font-semibold text-[var(--ism-text)]">Reset academic year</h3>
              <p className="mt-1 text-[13px] text-[var(--ism-text-secondary)]">
                Clears calendar, standards, classes, curriculum, assignments, timetables, substitutions, and imports for one selected year. Shared school teachers, subjects, and rooms are preserved.
              </p>
            </div>
          </div>

          <div className="mt-4 space-y-2.5">
            <Field label="Academic year to reset" htmlFor="dm-year-reset">
              <select
                id="dm-year-reset"
                aria-label="Academic year to reset"
                value={resolvedYearId}
                onChange={(e) => setYearToReset(e.target.value)}
                disabled={!summary || summary.academicYears.length === 0}
                className="h-9.5 w-full rounded-lg border border-[var(--ism-border-strong)] bg-[var(--ism-surface)] px-3 text-[13px] text-[var(--ism-text)]"
              >
                {summary?.academicYears.length ? (
                  summary.academicYears.map((y) => (
                    <option key={y.id} value={y.id}>
                      {y.label} ({y.status})
                    </option>
                  ))
                ) : (
                  <option value="">No academic years configured</option>
                )}
              </select>
            </Field>
            <label className="flex items-center gap-2 text-[12.5px] text-[var(--ism-text-secondary)] cursor-pointer">
              <input
                type="checkbox"
                checked={removeAcademicYear}
                onChange={(e) => setRemoveAcademicYear(e.target.checked)}
                className="h-4 w-4 accent-red-600"
              />
              Also delete the empty academic year record itself
            </label>
          </div>

          <div className="mt-auto pt-4">
            <Button
              variant="secondary"
              disabled={!resolvedYearId || previewResetMut.isPending}
              onClick={() =>
                previewResetMut.mutate({
                  action: "ACADEMIC_YEAR_RESET",
                  academicYearId: resolvedYearId,
                  removeAcademicYear,
                })
              }
              className="w-full sm:w-auto border-amber-300 text-amber-800 hover:bg-amber-50 dark:border-amber-800 dark:text-amber-200 dark:hover:bg-amber-950/40"
            >
              <CalendarX2 className="h-4 w-4" />
              Reset academic year
            </Button>
          </div>
        </Card>

        {/* Option C — Complete school data reset */}
        <Card className="flex flex-col border-red-200 p-5 dark:border-red-900/60">
          <div className="flex items-start gap-3">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-red-50 text-red-700 dark:bg-red-950/50 dark:text-red-300">
              <ShieldAlert className="h-4.5 w-4.5" />
            </div>
            <div>
              <h3 className="text-[15px] font-semibold text-red-700 dark:text-red-300">Reset all school data</h3>
              <p className="mt-1 text-[13px] text-[var(--ism-text-secondary)]">
                Permanently removes <strong>all</strong> operational data for your school — teachers, classes, subjects, rooms, calendars, assignments, timetables, substitutions, and imports — while keeping your login account and school name ready for a fresh setup.
              </p>
            </div>
          </div>

          <ul className="mt-4 space-y-1 rounded-lg bg-red-50/70 p-3 text-[12px] text-red-900 dark:bg-red-950/30 dark:text-red-200">
            <li>• Keeps your email, password, school identity, and authorized ownership.</li>
            <li>• Other schools in iSM Timetables are completely unaffected.</li>
            <li>• Requires password reauthentication and typing <code>RESET</code> or your school name.</li>
          </ul>

          <div className="mt-auto pt-4">
            <Button
              variant="danger"
              disabled={!summary || previewResetMut.isPending}
              onClick={() => previewResetMut.mutate({ action: "FULL_SCHOOL_RESET" })}
              className="w-full sm:w-auto"
            >
              <ShieldAlert className="h-4 w-4" />
              Reset all school data
            </Button>
          </div>
        </Card>

        {/* Option D — Delete account permanently */}
        <Card className="flex flex-col border-red-300 bg-red-50/20 p-5 dark:border-red-900/80 dark:bg-red-950/10">
          <div className="flex items-start gap-3">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-red-100 text-red-800 dark:bg-red-950/70 dark:text-red-200">
              <UserX className="h-4.5 w-4.5" />
            </div>
            <div>
              <h3 className="text-[15px] font-semibold text-red-800 dark:text-red-200">Delete account permanently</h3>
              <p className="mt-1 text-[13px] text-[var(--ism-text-secondary)]">
                Different from resetting school data: this removes all school records, ends all active sessions, erases your personal login credentials, and closes access permanently.
              </p>
            </div>
          </div>

          <p className="mt-4 text-[12px] text-[var(--ism-text-muted)]">
            Blocked automatically if your account belongs to multiple schools or if other active members share this school.
          </p>

          <div className="mt-auto pt-4">
            <Button
              variant="danger"
              disabled={!summary || previewAccountMut.isPending}
              onClick={() => previewAccountMut.mutate()}
              className="w-full sm:w-auto"
            >
              <UserX className="h-4 w-4" />
              Delete account permanently
            </Button>
          </div>
        </Card>
      </div>

      {/* Minimal Audit History */}
      <Card className="p-5">
        <div className="flex items-center gap-2 border-b border-[var(--ism-border)] pb-3">
          <History className="h-4 w-4 text-[var(--ism-text-muted)]" />
          <h2 className="text-[14.5px] font-semibold text-[var(--ism-text)]">Recent deletion &amp; reset history</h2>
        </div>
        {auditQuery.isLoading ? (
          <Skeleton className="mt-3 h-16 w-full" />
        ) : !auditQuery.data || auditQuery.data.length === 0 ? (
          <p className="mt-3 text-[13px] text-[var(--ism-text-muted)]">No reset or deletion events recorded yet.</p>
        ) : (
          <div className="mt-3 overflow-x-auto">
            <table className="w-full min-w-[540px] text-left text-[12.5px]">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[var(--ism-text-muted)]">
                  <th className="py-2 pr-4 font-medium">Action</th>
                  <th className="py-2 pr-4 font-medium">Outcome</th>
                  <th className="py-2 pr-4 font-medium">When</th>
                  <th className="py-2 font-medium">Reference ID</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {auditQuery.data.map((ev) => (
                  <tr key={ev.id}>
                    <td className="py-2.5 pr-4 font-medium text-[var(--ism-text)]">{humanLabel(ev.action)}</td>
                    <td className="py-2.5 pr-4">
                      <Badge tone={ev.outcome === "SUCCESS" ? "success" : "danger"}>{ev.outcome}</Badge>
                    </td>
                    <td className="py-2.5 pr-4 text-[var(--ism-text-secondary)]">
                      {new Date(ev.occurredAt).toLocaleString()}
                    </td>
                    <td className="py-2.5 font-mono text-[11px] text-[var(--ism-text-muted)]">
                      {ev.correlationId.slice(0, 12)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      {/* Two-Stage Confirmation Dialog */}
      <Dialog
        open={stage !== "closed"}
        onClose={closeDialog}
        title={
          isAccountMode
            ? "Delete account permanently?"
            : activePreview?.action === "FULL_SCHOOL_RESET"
              ? "Reset all school data?"
              : activePreview?.action === "ACADEMIC_YEAR_RESET"
                ? `Reset academic year ${activePreview.academicYearLabel ?? ""}?`
                : "Clear generated timetables?"
        }
        description={
          stage === "review"
            ? "Stage 1 of 2 — Review every record that will be permanently removed."
            : "Stage 2 of 2 — Confirm your identity to execute this irreversible action."
        }
        maxWidthClass="max-w-lg"
      >
        {stage === "review" ? (
          <div className="space-y-4 text-[13px]">
            <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/50 p-3">
              <p>
                <span className="text-[var(--ism-text-muted)]">School:</span>{" "}
                <strong className="text-[var(--ism-text)]">{isAccountMode ? accountPreview?.schoolName : activePreview?.schoolName}</strong>
              </p>
              <p className="mt-1">
                <span className="text-[var(--ism-text-muted)]">Account:</span>{" "}
                <strong className="text-[var(--ism-text)]">{isAccountMode ? accountPreview?.ownerEmail : activePreview?.ownerEmail}</strong>
              </p>
            </div>

            {currentBlockers.length > 0 && (
              <div className="rounded-lg border border-red-300 bg-red-50 p-3 text-red-900 dark:border-red-800 dark:bg-red-950/40 dark:text-red-200">
                <div className="flex items-center gap-2 font-semibold">
                  <AlertTriangle className="h-4 w-4" /> Action blocked
                </div>
                <ul className="mt-1.5 list-disc pl-5 space-y-1 text-[12.5px]">
                  {currentBlockers.map((b) => (
                    <li key={b}>{b}</li>
                  ))}
                </ul>
              </div>
            )}

            <div>
              <p className="font-semibold text-[var(--ism-text)]">Records that will be permanently removed:</p>
              <div className="mt-2 grid grid-cols-2 gap-2">
                {Object.entries(currentCounts).map(([k, v]) => (
                  <div key={k} className="flex items-center justify-between rounded border border-[var(--ism-border)] px-2.5 py-1.5 text-[12.5px]">
                    <span className="text-[var(--ism-text-secondary)]">{humanLabel(k)}</span>
                    <span className="font-semibold tabular-nums text-[var(--ism-text)]">{v}</span>
                  </div>
                ))}
              </div>
            </div>

            {!isAccountMode && activePreview && (
              <div className="rounded-lg border border-emerald-200 bg-emerald-50/70 p-3 text-[12.5px] text-emerald-900 dark:border-emerald-900/60 dark:bg-emerald-950/30 dark:text-emerald-200">
                <p className="font-semibold">Preserved safely:</p>
                <p className="mt-1">{activePreview.preservedItems.join(" · ")}</p>
              </div>
            )}

            {isAccountMode && accountPreview && (
              <div className="rounded-lg border border-amber-200 bg-amber-50/70 p-3 text-[12px] text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/30 dark:text-amber-200 space-y-1">
                {accountPreview.retentionNotice.map((line) => (
                  <p key={line}>• {line}</p>
                ))}
              </div>
            )}

            <p className="text-[12px] text-[var(--ism-text-muted)]">
              Want a printable copy first?{" "}
              <Link to="/app/reports" onClick={closeDialog} className="font-medium text-[var(--ism-primary-text)] hover:underline">
                Export Excel/PDF reports
              </Link>{" "}
              (note: reports are not restorable full backups).
            </p>
          </div>
        ) : (
          <div className="space-y-4 text-[13px]">
            {dialogError && (
              <div role="alert" className="rounded-lg border border-red-300 bg-red-50 p-3 text-[12.5px] text-red-900 dark:border-red-800 dark:bg-red-950/40 dark:text-red-200">
                {dialogError}
              </div>
            )}

            <Field label="Current account password" htmlFor="dm-confirm-password">
              <Input
                id="dm-confirm-password"
                type="password"
                autoComplete="current-password"
                value={currentPassword}
                onChange={(e) => setCurrentPassword(e.target.value)}
                placeholder="Enter your current password"
              />
            </Field>

            <Field
              htmlFor="dm-confirm-phrase"
              label={
                isAccountMode
                  ? `Type ${accountPreview?.requiredTypedPhrase ?? "DELETE"} or your email (${accountPreview?.ownerEmail ?? ""})`
                  : `Type ${activePreview?.requiredTypedPhrase ?? "RESET"} or your school name (${activePreview?.schoolName ?? ""})`
              }
            >
              <Input
                id="dm-confirm-phrase"
                type="text"
                autoComplete="off"
                value={typedPhrase}
                onChange={(e) => setTypedPhrase(e.target.value)}
                placeholder={isAccountMode ? "DELETE" : "RESET"}
              />
            </Field>

            <label className="flex items-start gap-2.5 rounded-lg border border-red-200 bg-red-50/50 p-3 text-[12.5px] text-red-900 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-200 cursor-pointer">
              <input
                type="checkbox"
                checked={acknowledged}
                onChange={(e) => setAcknowledged(e.target.checked)}
                className="mt-0.5 h-4 w-4 accent-red-600"
              />
              <span>
                I understand this action permanently deletes the listed records and cannot be undone.
              </span>
            </label>
          </div>
        )}
        <div className="mt-5 flex flex-wrap justify-end gap-2 border-t border-[var(--ism-border)] pt-4">
          {stage === "review" ? (
            <>
              <Button variant="secondary" onClick={closeDialog}>
                Cancel
              </Button>
              <Button
                variant="danger"
                disabled={Boolean(currentBlocked)}
                onClick={() => {
                  setDialogError(null);
                  setStage("confirm");
                }}
              >
                Continue to confirmation
              </Button>
            </>
          ) : (
            <>
              <Button variant="secondary" onClick={() => setStage("review")}>
                Back
              </Button>
              <Button
                variant="danger"
                disabled={!canSubmitConfirm}
                loading={confirmResetMut.isPending || confirmAccountMut.isPending}
                onClick={() => {
                  setDialogError(null);
                  if (isAccountMode) confirmAccountMut.mutate();
                  else confirmResetMut.mutate();
                }}
              >
                {isAccountMode
                  ? "Delete account permanently"
                  : activePreview?.action === "FULL_SCHOOL_RESET"
                    ? "Reset all school data"
                    : "Confirm reset"}
              </Button>
            </>
          )}
        </div>
      </Dialog>
    </div>
  );
}
