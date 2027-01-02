import { useEffect, useMemo, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  CheckCircle2,
  Download,
  Lock,
  Printer,
  RefreshCw,
  Settings2,
  Sparkles,
  Unlock,
  UserMinus,
  Users,
} from "lucide-react";
import { Badge, Card } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { compareAcademicNatural } from "../../lib/utilities/naturalSort";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { schoolApi } from "../school/schoolApi";
import { teachersApi } from "../teachers/teachersApi";
import {
  substitutionsApi,
  type AbsenceCategory,
  type AbsenceScope,
  type CandidateScore,
  type EligibilityMode,
  type SubstitutionAssignmentView,
  type SubstitutionPolicy,
} from "./substitutionsApi";

const todayIso = () => new Date().toISOString().slice(0, 10);

export default function SubstitutionsPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const toast = useToast();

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

  const [date, setDate] = useState(todayIso);
  const [tab, setTab] = useState<"register" | "history" | "workload">("register");
  const [policyOpen, setPolicyOpen] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  // Absence creation state
  const [selectedTeacherIds, setSelectedTeacherIds] = useState<string[]>([]);
  const [endDate, setEndDate] = useState(todayIso);
  const [scope, setScope] = useState<AbsenceScope>("FULL_DAY");
  const [selectedSlotIds, setSelectedSlotIds] = useState<string[]>([]);
  const [category, setCategory] = useState<AbsenceCategory>("SICK");
  const [privateNotes, setPrivateNotes] = useState("");

  // Candidate comparison modal state
  const [editingRow, setEditingRow] = useState<SubstitutionAssignmentView | null>(null);
  const [candidates, setCandidates] = useState<CandidateScore[]>([]);
  const [loadingCandidates, setLoadingCandidates] = useState(false);

  const wsQuery = useQuery({
    queryKey: ["school", schoolId, "substitutions", selectedYearId, date],
    queryFn: ({ signal }) => substitutionsApi.getWorkspace(selectedYearId!, date, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });
  const teachersQuery = useQuery({
    queryKey: ["school", schoolId, "teachers", "all"],
    queryFn: ({ signal }) => teachersApi.listTeachers({ size: 200 }, signal),
    enabled: Boolean(schoolId),
  });
  const currentDateObj = new Date(date + "T00:00:00");
  const workloadQuery = useQuery({
    queryKey: ["school", schoolId, "substitutions-workload", currentDateObj.getFullYear(), currentDateObj.getMonth() + 1],
    queryFn: ({ signal }) => substitutionsApi.getMonthlyWorkload(currentDateObj.getFullYear(), currentDateObj.getMonth() + 1, signal),
    enabled: Boolean(schoolId && tab === "workload"),
  });

  const sortedTeachers = useMemo(() => {
    const items = teachersQuery.data?.items ?? [];
    return [...items].filter((t) => t.active).sort((a, b) => compareAcademicNatural(a.teacherCode || a.displayName, b.teacherCode || b.displayName));
  }, [teachersQuery.data]);

  const ws = wsQuery.data;
  const plan = ws?.plan ?? null;
  const [policyDraft, setPolicyDraft] = useState<SubstitutionPolicy | null>(null);
  useEffect(() => {
    if (ws?.policy) setPolicyDraft(ws.policy);
  }, [ws?.policy]);

  const invalidateAll = () => {
    void wsQuery.refetch();
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "substitutions-summary"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "substitutions-workload"] });
  };

  const addAbsenceMut = useMutation({
    mutationFn: async () => {
      if (!selectedYearId || selectedTeacherIds.length === 0) throw new Error("Select at least one teacher.");
      for (const tid of selectedTeacherIds) {
        await substitutionsApi.createAbsence({
          academicYearId: selectedYearId,
          teacherId: tid,
          startDate: date,
          endDate: endDate >= date ? endDate : date,
          scope,
          slotIds: scope === "SELECTED_PERIODS" ? selectedSlotIds : [],
          category,
          privateNotes: privateNotes.trim() || undefined,
        });
      }
    },
    onSuccess: () => {
      setErrorMsg(null);
      setSelectedTeacherIds([]);
      setSelectedSlotIds([]);
      setPrivateNotes("");
      toast.notify({ tone: "success", title: "Absence recorded", description: "Affected lessons updated for " + date });
      invalidateAll();
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not record absence."),
  });

  const cancelAbsenceMut = useMutation({
    mutationFn: (id: string) => substitutionsApi.cancelAbsence(id),
    onSuccess: () => {
      toast.notify({ tone: "info", title: "Absence cancelled" });
      invalidateAll();
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not cancel absence."),
  });

  const suggestMut = useMutation({
    mutationFn: () => substitutionsApi.suggest(selectedYearId!, date),
    onSuccess: (p) => {
      setErrorMsg(null);
      toast.notify({
        tone: p.uncoveredPeriods > 0 ? "info" : "success",
        title: "Substitutions generated",
        description: `${p.coveredPeriods} covered · ${p.uncoveredPeriods} uncovered (${p.solverDurationMs} ms)`,
      });
      invalidateAll();
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Generation failed."),
  });

  const confirmMut = useMutation({
    mutationFn: () => {
      if (!plan) throw new Error("No plan to confirm.");
      return substitutionsApi.confirmPlan(plan.id, plan.versionLock, `sub-confirm-${plan.id}-${plan.versionLock}`);
    },
    onSuccess: () => {
      setErrorMsg(null);
      toast.notify({ tone: "success", title: "Daily substitution plan confirmed" });
      invalidateAll();
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Confirmation failed."),
  });

  const assignMut = useMutation({
    mutationFn: (vars: { row: SubstitutionAssignmentView; subId: string | null; locked: boolean }) =>
      substitutionsApi.manualAssign(plan!.id, vars.row.id, {
        expectedVersion: vars.row.versionLock,
        substituteTeacherId: vars.subId,
        locked: vars.locked,
      }),
    onSuccess: () => {
      setEditingRow(null);
      toast.notify({ tone: "success", title: "Substitution updated" });
      invalidateAll();
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not update substitution."),
  });

  const policyMut = useMutation({
    mutationFn: () => substitutionsApi.updatePolicy(selectedYearId!, policyDraft!),
    onSuccess: () => {
      setPolicyOpen(false);
      toast.notify({ tone: "success", title: "Substitution policy saved" });
      invalidateAll();
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not save policy."),
  });

  const openCandidates = async (row: SubstitutionAssignmentView) => {
    setEditingRow(row);
    setLoadingCandidates(true);
    try {
      const list = await substitutionsApi.listCandidates(row.id, selectedYearId!, date);
      setCandidates(list);
    } catch {
      setCandidates([]);
    } finally {
      setLoadingCandidates(false);
    }
  };

  return (
    <div className="space-y-5">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Teacher substitutions
          </h1>
          <p className="mt-0.5 text-[13px] text-[var(--ism-text-secondary)]">
            Manage daily absences, generate conflict-free cover plans, and export distributed schedules.
            {ws?.timezone && <span className="ml-1.5 text-[var(--ism-text-muted)]">({ws.timezone})</span>}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <input
            type="date"
            aria-label="Substitution date"
            value={date}
            onChange={(e) => {
              setDate(e.target.value);
              if (endDate < e.target.value) setEndDate(e.target.value);
            }}
            className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
          />
          <Button variant="outline" size="sm" onClick={() => setPolicyOpen(true)} disabled={!policyDraft}>
            <Settings2 className="h-3.5 w-3.5" /> Policy
          </Button>
          <Button variant="outline" size="sm" onClick={() => invalidateAll()}>
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </Button>
        </div>
      </div>

      {errorMsg && <ErrorPanel message={errorMsg} onRetry={() => setErrorMsg(null)} />}

      {plan?.publicationStale && (
        <div className="flex items-start gap-2.5 rounded-xl border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] p-3.5 text-[13px]">
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-warning)]" />
          <div>
            <strong>Published timetable updated:</strong>{" "}
            This plan was created from an earlier version. Review affected lessons and regenerate before confirming.
          </div>
        </div>
      )}

      {/* KPI Strip */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
        {[
          { label: "Absent teachers", val: ws?.absentTeachers.length ?? 0, tone: "text-[var(--ism-text)]" },
          { label: "Affected periods", val: plan?.totalAffectedPeriods ?? ws?.affectedLessons.reduce((a, b) => a + b.durationPeriods, 0) ?? 0, tone: "text-[var(--ism-text)]" },
          { label: "Covered periods", val: plan?.coveredPeriods ?? 0, tone: "text-[var(--ism-success)]" },
          { label: "Uncovered periods", val: plan?.uncoveredPeriods ?? 0, tone: (plan?.uncoveredPeriods ?? 0) > 0 ? "text-[var(--ism-danger)]" : "text-[var(--ism-text-secondary)]" },
          { label: "Available subs", val: ws?.availableSummary.length ?? 0, tone: "text-[var(--ism-primary-text)]" },
        ].map((k) => (
          <Card key={k.label} className="p-3.5">
            <p className="text-[11px] text-[var(--ism-text-muted)]">{k.label}</p>
            <p className={cn("mt-0.5 text-[22px] font-semibold tabular-nums", k.tone)}>{formatNumber(k.val)}</p>
          </Card>
        ))}
      </div>

      {!ws?.publishedVersionId && !wsQuery.isLoading && (
        <EmptyState
          icon={<Users className="h-5 w-5" />}
          title="No published timetable yet"
          description="Publish an academic-year timetable first so substitutions can overlay it safely without changing the baseline."
        />
      )}

      {ws?.publishedVersionId && (
        <div className="grid gap-5 lg:grid-cols-12">
          {/* Left: Absence entry + Active absences */}
          <Card className="p-4 space-y-4 lg:col-span-4">
            <h2 className="flex items-center gap-2 text-[14.5px] font-semibold text-[var(--ism-text)]">
              <UserMinus className="h-4 w-4 text-[var(--ism-primary-text)]" /> Mark teacher absent
            </h2>

            <div className="space-y-2">
              <label className="block text-[11.5px] font-medium text-[var(--ism-text-secondary)]">
                Select absent teacher(s)
              </label>
              <select
                aria-label="Absent teacher"
                multiple
                size={4}
                value={selectedTeacherIds}
                onChange={(e) => setSelectedTeacherIds(Array.from(e.target.selectedOptions, (o) => o.value))}
                className="w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] p-1.5 text-[12.5px]"
              >
                {sortedTeachers.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.displayName}
                  </option>
                ))}
              </select>
            </div>

            <div className="grid grid-cols-2 gap-2">
              <div>
                <label className="block text-[11px] font-medium text-[var(--ism-text-secondary)]">End date</label>
                <input
                  type="date"
                  value={endDate}
                  min={date}
                  onChange={(e) => setEndDate(e.target.value)}
                  className="mt-1 h-8 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
                />
              </div>
              <div>
                <label className="block text-[11px] font-medium text-[var(--ism-text-secondary)]">Scope</label>
                <select
                  value={scope}
                  onChange={(e) => setScope(e.target.value as AbsenceScope)}
                  className="mt-1 h-8 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
                >
                  <option value="FULL_DAY">Full day</option>
                  <option value="SELECTED_PERIODS">Selected periods</option>
                </select>
              </div>
            </div>

            {scope === "SELECTED_PERIODS" && (
              <div className="flex flex-wrap gap-1.5">
                {(ws?.teachingSlotsForDay ?? []).map((sl) => {
                  const active = selectedSlotIds.includes(sl.id);
                  return (
                    <button
                      key={sl.id}
                      type="button"
                      onClick={() => setSelectedSlotIds((prev) => active ? prev.filter((x) => x !== sl.id) : [...prev, sl.id])}
                      className={cn(
                        "rounded-md border px-2 py-1 text-[11.5px] font-medium",
                        active ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "border-[var(--ism-border)]"
                      )}
                    >
                      {sl.label}
                      {sl.startTime && sl.endTime ? ` (${sl.startTime.slice(0, 5)}–${sl.endTime.slice(0, 5)})` : ""}
                    </button>
                  );
                })}
              </div>
            )}

            <div className="grid grid-cols-2 gap-2">
              <div>
                <label className="block text-[11px] font-medium text-[var(--ism-text-secondary)]">Category (private)</label>
                <select
                  value={category}
                  onChange={(e) => setCategory(e.target.value as AbsenceCategory)}
                  className="mt-1 h-8 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
                >
                  <option value="SICK">Sick leave</option>
                  <option value="CASUAL">Casual</option>
                  <option value="OFFICIAL_DUTY">Official duty</option>
                  <option value="TRAINING">Training</option>
                  <option value="PERSONAL">Personal</option>
                  <option value="OTHER">Other</option>
                </select>
              </div>
            </div>
            <div>
              <label className="block text-[11px] font-medium text-[var(--ism-text-secondary)]">
                Private notes (excluded from all exports)
              </label>
              <input
                type="text"
                value={privateNotes}
                onChange={(e) => setPrivateNotes(e.target.value)}
                placeholder="Optional internal note"
                className="mt-1 h-8 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
              />
            </div>

            <Button
              size="sm"
              className="w-full"
              loading={addAbsenceMut.isPending}
              disabled={selectedTeacherIds.length === 0}
              onClick={() => addAbsenceMut.mutate()}
            >
              Record absence
            </Button>

            {/* Active absences list */}
            <div className="border-t border-[var(--ism-border)] pt-3 space-y-2">
              <p className="text-[12px] font-semibold text-[var(--ism-text)]">
                Absent on {date} ({ws.absentTeachers.length})
              </p>
              {ws.absentTeachers.length === 0 ? (
                <p className="text-[12px] text-[var(--ism-text-muted)]">No absences recorded for this date.</p>
              ) : (
                <div className="space-y-1.5">
                  {ws.absentTeachers.map((a) => (
                    <div key={a.id} className="flex items-center justify-between gap-2 rounded-lg border border-[var(--ism-border)] px-2.5 py-2 text-[12px]">
                      <div className="min-w-0">
                        <p className="font-medium truncate text-[var(--ism-text)]">{a.teacherName}</p>
                        <p className="text-[11px] text-[var(--ism-text-muted)]">
                          {a.scope === "FULL_DAY" ? "Full day" : `${a.slotIds.length} period(s)`} · {a.startDate === a.endDate ? a.startDate : `${a.startDate} → ${a.endDate}`}
                        </p>
                      </div>
                      <Button variant="ghost" size="sm" onClick={() => cancelAbsenceMut.mutate(a.id)}>
                        Cancel
                      </Button>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </Card>

          {/* Right: Register / History / Workload */}
          <Card className="p-4 space-y-4 lg:col-span-8">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex gap-1.5">
                {(["register", "history", "workload"] as const).map((t) => (
                  <button
                    key={t}
                    type="button"
                    onClick={() => setTab(t)}
                    className={cn(
                      "rounded-lg px-3 py-1.5 text-[12.5px] font-medium transition-colors",
                      tab === t ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)]"
                    )}
                  >
                    {t === "register" ? "Daily plan" : t === "history" ? "History" : "Monthly workload"}
                  </button>
                ))}
              </div>
              <div className="flex flex-wrap gap-1.5 print:hidden">
                <Button
                  size="sm"
                  loading={suggestMut.isPending}
                  disabled={ws.absentTeachers.length === 0}
                  onClick={() => suggestMut.mutate()}
                >
                  <Sparkles className="h-3.5 w-3.5" /> Auto-suggest
                </Button>
                {plan && plan.status !== "CONFIRMED" && (
                  <Button
                    size="sm"
                    variant="outline"
                    loading={confirmMut.isPending}
                    onClick={() => confirmMut.mutate()}
                  >
                    <CheckCircle2 className="h-3.5 w-3.5" /> Confirm plan
                  </Button>
                )}
                {plan && (
                  <>
                    <Button variant="outline" size="sm" onClick={() => void substitutionsApi.exportXlsx(selectedYearId!, date)}>
                      <Download className="h-3.5 w-3.5" /> Excel
                    </Button>
                    <Button variant="outline" size="sm" onClick={() => void substitutionsApi.exportPdf(selectedYearId!, date)}>
                      <Download className="h-3.5 w-3.5" /> PDF
                    </Button>
                    <Button variant="ghost" size="sm" onClick={() => window.print()}>
                      <Printer className="h-3.5 w-3.5" />
                    </Button>
                  </>
                )}
              </div>
            </div>

            {tab === "register" && (
              <>
                {!plan ? (
                  <p className="py-8 text-center text-[13px] text-[var(--ism-text-muted)]">
                    {ws.absentTeachers.length === 0
                      ? "Mark one or more teachers absent to preview affected lessons and generate substitutions."
                      : `${ws.affectedLessons.length} lesson group(s) affected. Click Auto-suggest to optimize coverage globally.`}
                  </p>
                ) : (
                  <div className="space-y-2">
                    <div className="flex items-center justify-between text-[12px] text-[var(--ism-text-secondary)]">
                      <span>
                        Plan status: <Badge tone={plan.status === "CONFIRMED" ? "success" : plan.status === "NEEDS_REVIEW" ? "warning" : "brand"}>{plan.status}</Badge>
                        {plan.publishedVersionNumber && <span className="ml-2">Baseline v{plan.publishedVersionNumber}</span>}
                      </span>
                      <span>Prepared in {plan.solverDurationMs} ms</span>
                    </div>
                    <div className="overflow-x-auto rounded-lg border border-[var(--ism-border)]">
                      <table className="w-full text-left text-[12.5px]">
                        <thead className="bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                          <tr>
                            <th className="px-3 py-2">Period</th>
                            <th className="px-2 py-2">Class</th>
                            <th className="px-2 py-2">Subject</th>
                            <th className="px-2 py-2">Original</th>
                            <th className="px-2 py-2">Substitute</th>
                            <th className="px-2 py-2">Reason</th>
                            <th className="px-3 py-2 text-right print:hidden">Actions</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-[var(--ism-border)]">
                          {plan.assignments.map((row) => (
                            <tr key={row.id}>
                              <td className="px-3 py-2 font-medium">{row.slotLabel}</td>
                              <td className="px-2 py-2">{row.classLabel}</td>
                              <td className="px-2 py-2 font-medium">{row.subjectCode}</td>
                              <td className="px-2 py-2 text-[var(--ism-text-secondary)]">{row.originalTeacherName}</td>
                              <td className="px-2 py-2">
                                {row.substituteTeacherName ? (
                                  <span className="font-medium text-[var(--ism-success)]">{row.substituteTeacherName}</span>
                                ) : (
                                  <Badge tone="danger">UNCOVERED</Badge>
                                )}
                              </td>
                              <td className="px-2 py-2 text-[11.5px] text-[var(--ism-text-secondary)]">{row.explanation}</td>
                              <td className="px-3 py-2 text-right whitespace-nowrap print:hidden">
                                <Button variant="ghost" size="sm" onClick={() => void openCandidates(row)}>
                                  Change
                                </Button>
                                <Button
                                  variant="ghost"
                                  size="sm"
                                  aria-label={row.locked ? "Unlock substitution" : "Lock substitution"}
                                  onClick={() => assignMut.mutate({ row, subId: row.substituteTeacherId, locked: !row.locked })}
                                >
                                  {row.locked ? <Lock className="h-3.5 w-3.5 text-[var(--ism-primary-text)]" /> : <Unlock className="h-3.5 w-3.5" />}
                                </Button>
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  </div>
                )}
              </>
            )}

            {tab === "history" && (
              <div className="divide-y divide-[var(--ism-border)] text-[12.5px]">
                {ws.recentHistory.length === 0 ? (
                  <p className="py-8 text-center text-[var(--ism-text-muted)]">No historical substitution plans yet.</p>
                ) : (
                  ws.recentHistory.map((h) => (
                    <button
                      key={h.planId}
                      type="button"
                      onClick={() => { setDate(h.planDate); setTab("register"); }}
                      className="flex w-full items-center justify-between py-2.5 text-left hover:bg-[var(--ism-surface-muted)]/40 px-2 rounded"
                    >
                      <span className="font-medium text-[var(--ism-text)]">{h.planDate}</span>
                      <span className="text-[var(--ism-text-secondary)]">{h.coveredPeriods}/{h.totalAffectedPeriods} covered</span>
                      <Badge tone={h.status === "CONFIRMED" ? "success" : h.publicationStale ? "warning" : "brand"}>{h.status}</Badge>
                    </button>
                  ))
                )}
              </div>
            )}

            {tab === "workload" && (
              <div className="overflow-x-auto rounded-lg border border-[var(--ism-border)]">
                <table className="w-full text-left text-[12.5px]">
                  <thead className="bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                    <tr>
                      <th className="px-3 py-2">Code</th>
                      <th className="px-2 py-2">Teacher</th>
                      <th className="px-2 py-2">Confirmed periods</th>
                      <th className="px-3 py-2">Days covered</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[var(--ism-border)]">
                    {(workloadQuery.data ?? []).map((w) => (
                      <tr key={w.teacherId}>
                        <td className="px-3 py-2 font-medium">{w.teacherName}</td>
                        <td className="px-2 py-2 font-medium">{w.teacherName}</td>
                        <td className="px-2 py-2 tabular-nums">{w.confirmedPeriods}</td>
                        <td className="px-3 py-2 tabular-nums">{w.totalDaysCovered}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Card>
        </div>
      )}

      {/* Candidate Comparison Dialog */}
      <Dialog
        open={Boolean(editingRow)}
        onClose={() => setEditingRow(null)}
        title={editingRow ? `Select substitute · ${editingRow.classLabel} ${editingRow.subjectCode} (${editingRow.slotLabel})` : "Select substitute"}
      >
        {loadingCandidates ? (
          <p className="py-4 text-[13px] text-[var(--ism-text-muted)]">Finding eligible substitutes…</p>
        ) : (
          <div className="space-y-2 max-h-80 overflow-y-auto">
            {candidates.map((c) => (
              <button
                key={c.teacherId}
                type="button"
                onClick={() => editingRow && assignMut.mutate({ row: editingRow, subId: c.teacherId, locked: true })}
                className="flex w-full items-center justify-between gap-2 rounded-lg border border-[var(--ism-border)] p-3 text-left hover:border-[var(--ism-primary)]"
              >
                <div>
                  <p className="text-[13px] font-medium text-[var(--ism-text)]">{c.teacherName}</p>
                  <p className="text-[11.5px] text-[var(--ism-text-secondary)]">{c.explanation}</p>
                </div>
                <Badge tone="brand">Score {c.score}</Badge>
              </button>
            ))}
            {candidates.length === 0 && (
              <p className="text-[13px] text-[var(--ism-text-muted)]">No eligible free substitutes satisfy current school policy.</p>
            )}
            <div className="pt-2 flex justify-end gap-2">
              <Button variant="outline" size="sm" onClick={() => editingRow && assignMut.mutate({ row: editingRow, subId: null, locked: false })}>
                Mark uncovered
              </Button>
            </div>
          </div>
        )}
      </Dialog>

      {/* Policy Dialog */}
      <Dialog open={policyOpen && Boolean(policyDraft)} onClose={() => setPolicyOpen(false)} title="Substitution policy">
        {policyDraft && (
          <div className="space-y-3 text-[13px]">
            <div>
              <label className="block text-[12px] font-medium mb-1">Eligibility rule</label>
              <select
                value={policyDraft.eligibilityMode}
                onChange={(e) => setPolicyDraft({ ...policyDraft, eligibilityMode: e.target.value as EligibilityMode })}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2"
              >
                <option value="SAME_SUBJECT_AND_STANDARD">Same subject and standard</option>
                <option value="SAME_SUBJECT">Same subject (any standard)</option>
                <option value="GENERAL_SUPERVISION">General supervision (any eligible teacher)</option>
              </select>
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="block text-[12px] font-medium mb-1">Max subs / day</label>
                <input
                  type="number"
                  min={0}
                  max={8}
                  value={policyDraft.maxSubstitutionsPerDay}
                  onChange={(e) => setPolicyDraft({ ...policyDraft, maxSubstitutionsPerDay: Number(e.target.value) })}
                  className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2"
                />
              </div>
              <div>
                <label className="block text-[12px] font-medium mb-1">Max subs / week</label>
                <input
                  type="number"
                  min={0}
                  max={30}
                  value={policyDraft.maxSubstitutionsPerWeek}
                  onChange={(e) => setPolicyDraft({ ...policyDraft, maxSubstitutionsPerWeek: Number(e.target.value) })}
                  className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2"
                />
              </div>
            </div>
            <label className="flex items-center gap-2">
              <input
                type="checkbox"
                checked={policyDraft.allowPrincipalSubstitution}
                onChange={(e) => setPolicyDraft({ ...policyDraft, allowPrincipalSubstitution: e.target.checked })}
              />
              Allow principal to substitute
            </label>
            <label className="flex items-center gap-2">
              <input
                type="checkbox"
                checked={policyDraft.respectProtectedFreePeriods}
                onChange={(e) => setPolicyDraft({ ...policyDraft, respectProtectedFreePeriods: e.target.checked })}
              />
              Respect protected free periods
            </label>
            <div className="flex justify-end gap-2 pt-2">
              <Button variant="outline" size="sm" onClick={() => setPolicyOpen(false)}>Cancel</Button>
              <Button size="sm" loading={policyMut.isPending} onClick={() => policyMut.mutate()}>Save policy</Button>
            </div>
          </div>
        )}
      </Dialog>
    </div>
  );
}
