import { useEffect, useMemo, useState } from "react";
import { Link, useOutletContext, useSearchParams } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  Copy,
  Edit3,
  GraduationCap,
  Plus,
  RotateCcw,
  Save,
  Trash2,
  UserCheck,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { compareAcademicNatural, formatStandardLabel } from "../../lib/utilities/naturalSort";
import { buildLessonBlocks, formatCategoryLabel } from "../../lib/schoolConfig/helpers";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import { dashboardApi } from "../dashboard/dashboardApi";
import { classesApi } from "../classes/classesApi";
import { subjectsApi } from "../subjects/subjectsApi";
import { teachersApi } from "../teachers/teachersApi";
import { curriculumApi } from "./curriculumApi";
import type {
  EffectiveSubjectRequirementResponse,
  TeacherEligibilityItemDto,
} from "../../types/schoolConfigApi";

export default function CurriculumPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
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

  const [params, setParams] = useSearchParams();
  const tab = params.get("tab") === "eligibility" ? "eligibility" : "curriculum";
  function setTab(next: "curriculum" | "eligibility") {
    if (next === tab || saveEligMut.isPending) return;
    if (edited && !window.confirm("Discard unsaved teacher eligibility changes?")) return;
    setEdit(null);
    const updated = new URLSearchParams(params);
    if (next === "eligibility") updated.set("tab", next);
    else updated.delete("tab");
    setParams(updated, { replace: true });
  }
  const [scope, setScope] = useState<"standard" | "division">("standard");
  const [standardId, setStandardId] = useState("");
  const [classSectionId, setClassSectionId] = useState("");
  const [actionError, setActionError] = useState<ApiClientError | null>(null);

  // Add/Edit requirement dialog
  const [reqOpen, setReqOpen] = useState(false);
  const [reqSubjectId, setReqSubjectId] = useState("");
  const [reqIsOverride, setReqIsOverride] = useState(false);
  const [reqIsCreate, setReqIsCreate] = useState(true);
  const [reqEtag, setReqEtag] = useState<string | null>(null);
  const [weeklyPeriods, setWeeklyPeriods] = useState("6");
  const [doubleBlocks, setDoubleBlocks] = useState("0");
  const [dailyMax, setDailyMax] = useState("");
  const [minDistinctDays, setMinDistinctDays] = useState("");

  // Copy curriculum dialog
  const [copyOpen, setCopyOpen] = useState(false);
  const [copyTargetStdId, setCopyTargetStdId] = useState("");
  const [copyResult, setCopyResult] = useState<{ copied: number; skipped: number; failed: string[] } | null>(null);

  // Teacher Eligibility tab
  const [selectedTeacherId, setSelectedTeacherId] = useState("");
  const [edit, setEdit] = useState<{
    school: string; teacher: string; etag: string; rows: TeacherEligibilityItemDto[];
  } | null>(null);
  const [eligSearch, setEligSearch] = useState("");
  const [eligScopeStdId, setEligScopeStdId] = useState<string>("");
  const [subjectSearch, setSubjectSearch] = useState("");

  const setupQuery = useQuery({
    queryKey: ["school", schoolId, "config-status", selectedYearId],
    queryFn: ({ signal }) => dashboardApi.getConfigStatus(selectedYearId, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });
  const calendarMissing = setupQuery.data?.weeklyTeachingCapacity === 0;
  const standardsQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "standards"],
    queryFn: ({ signal }) => classesApi.listStandards(selectedYearId!, undefined, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const classesQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-sections"],
    queryFn: ({ signal }) => classesApi.listClassSections(selectedYearId!, {}, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const subjectsQuery = useQuery({
    queryKey: ["school", schoolId, "subjects-all"],
    queryFn: ({ signal }) => subjectsApi.listSubjects({ size: 200 }, signal),
    enabled: Boolean(schoolId),
  });

  const teachersQuery = useQuery({
    queryKey: ["school", schoolId, "teachers-for-elig"],
    queryFn: ({ signal }) => teachersApi.listTeachers({ size: 200, active: true }, signal),
    enabled: Boolean(schoolId && tab === "eligibility"),
  });

  const standards = useMemo(
    () =>
      (standardsQuery.data?.items ?? [])
        .filter((s) => s.active)
        .slice()
        .sort((a, b) => compareAcademicNatural(a.name, b.name)),
    [standardsQuery.data]
  );
  const activeClasses = useMemo(
    () =>
      (classesQuery.data?.items ?? [])
        .filter((c) => c.active)
        .slice()
        .sort((a, b) => compareAcademicNatural(a.displayName, b.displayName)),
    [classesQuery.data]
  );
  const activeSubjects = useMemo(() => (subjectsQuery.data?.items ?? []).filter((s) => s.active), [subjectsQuery.data]);

  useEffect(() => {
    if (!standardId && standards.length > 0) setStandardId(standards[0].id);
  }, [standards, standardId]);

  const stdClasses = useMemo(
    () => activeClasses.filter((c) => !standardId || c.standardId === standardId),
    [activeClasses, standardId]
  );

  useEffect(() => {
    if (scope === "division" && stdClasses.length > 0 && !stdClasses.some((c) => c.id === classSectionId)) {
      setClassSectionId(stdClasses[0].id);
    }
  }, [scope, stdClasses, classSectionId]);

  const stdReqsQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "std-reqs", standardId],
    queryFn: ({ signal }) => curriculumApi.listEffectiveRequirements(selectedYearId!, { standardId }, signal),
    enabled: Boolean(schoolId && selectedYearId && standardId && scope === "standard"),
  });

  const classCurrQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-curr", classSectionId],
    queryFn: ({ signal }) => curriculumApi.getClassCurriculum(selectedYearId!, classSectionId, signal),
    enabled: Boolean(schoolId && selectedYearId && classSectionId && scope === "division"),
  });

  // Sample class capacity for the standard view so principal sees real capacity warnings
  const sampleStdClassId = stdClasses[0]?.id ?? "";
  const sampleClassCurrQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-curr", sampleStdClassId],
    queryFn: ({ signal }) => curriculumApi.getClassCurriculum(selectedYearId!, sampleStdClassId, signal),
    enabled: Boolean(schoolId && selectedYearId && sampleStdClassId && scope === "standard"),
  });

  const eligQuery = useQuery({
    queryKey: ["school", schoolId, "teacher-elig", selectedTeacherId],
    queryFn: ({ signal }) => curriculumApi.getTeacherEligibilities(selectedTeacherId, signal),
    enabled: Boolean(schoolId && selectedTeacherId && tab === "eligibility"),
  });

  const eligTeacherMatches = Boolean(selectedTeacherId) && eligQuery.data?.data.teacherId === selectedTeacherId;
  const currentEligEtag = eligTeacherMatches ? eligQuery.data?.etag ?? null : null;

  // The original revision travels with the edits, even if the server refetches.
  const edited = edit?.school === schoolId && edit.teacher === selectedTeacherId ? edit : null;
  const eligDraft = edited?.rows ?? (eligTeacherMatches ? eligQuery.data?.data.eligibilities ?? [] : []);
  const stale = Boolean(edited && currentEligEtag && edited.etag !== currentEligEtag);

  useEffect(() => {
    if (!edited) return;
    const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = ""; };
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [edited]);

  function setEligDraft(update: (prev: TeacherEligibilityItemDto[]) => TeacherEligibilityItemDto[]) {
    if (!currentEligEtag || stale || saveEligMut.isPending) return;
    const rows = update(eligDraft);
    setEdit({ school: schoolId, teacher: selectedTeacherId, etag: edited?.etag ?? currentEligEtag, rows });
  }

  const currentTeachers = useMemo(() => teachersQuery.data?.items ?? [], [teachersQuery.data]);
  useEffect(() => {
    if (tab === "eligibility" && !selectedTeacherId && currentTeachers.length > 0) {
      setSelectedTeacherId(currentTeachers[0].id);
    }
  }, [tab, selectedTeacherId, currentTeachers]);

  function invalidateCurriculum() {
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "std-reqs"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "class-curr"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "coverage"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status", selectedYearId] });
  }

  const blockCheck = useMemo(
    () => buildLessonBlocks(Number(weeklyPeriods), Number(doubleBlocks)),
    [weeklyPeriods, doubleBlocks]
  );

  const saveReqMut = useMutation({
    mutationFn: () => {
      if (!selectedYearId) throw new Error("Select an academic year.");
      if (!blockCheck.valid) throw new Error(blockCheck.error ?? "Invalid lesson block split.");
      const payload = {
        weeklyPeriods: Number(weeklyPeriods),
        dailyMaxPeriods: dailyMax.trim() ? Number(dailyMax) : null,
        minDistinctDays: minDistinctDays.trim() ? Number(minDistinctDays) : null,
        blocks: blockCheck.blocks,
        active: true,
      };
      if (reqIsOverride) {
        return curriculumApi.upsertDivisionOverride(selectedYearId, classSectionId, reqSubjectId, payload, {
          etag: reqEtag,
          isCreate: reqIsCreate,
        });
      }
      return curriculumApi.upsertStandardRequirement(selectedYearId, standardId, reqSubjectId, payload, {
        etag: reqEtag,
        isCreate: reqIsCreate,
      });
    },
    onSuccess: () => {
      setActionError(null);
      setReqOpen(false);
      invalidateCurriculum();
      toast.notify({ title: reqIsOverride ? "Division override saved" : "Standard requirement saved", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const deleteStdReqMut = useMutation({
    mutationFn: async (r: EffectiveSubjectRequirementResponse) => {
      const fresh = await curriculumApi.getStandardRequirement(selectedYearId!, standardId, r.subjectId);
      await curriculumApi.deactivateStandardRequirement(selectedYearId!, standardId, r.subjectId, fresh.etag);
    },
    onSuccess: () => {
      setActionError(null);
      invalidateCurriculum();
      toast.notify({ title: "Standard requirement removed", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const restoreInheritanceMut = useMutation({
    mutationFn: async (r: EffectiveSubjectRequirementResponse) => {
      const fresh = await curriculumApi.getDivisionOverride(selectedYearId!, classSectionId, r.subjectId);
      await curriculumApi.deleteDivisionOverride(selectedYearId!, classSectionId, r.subjectId, fresh.etag);
    },
    onSuccess: () => {
      setActionError(null);
      invalidateCurriculum();
      toast.notify({ title: "Restored inherited standard requirement", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const copyMut = useMutation({
    mutationFn: async () => {
      const sourceItems = stdReqsQuery.data?.items ?? [];
      let copied = 0;
      let skipped = 0;
      const failed: string[] = [];
      for (const r of sourceItems) {
        try {
          await curriculumApi.upsertStandardRequirement(
            selectedYearId!,
            copyTargetStdId,
            r.subjectId,
            {
              weeklyPeriods: r.weeklyPeriods,
              dailyMaxPeriods: r.dailyMaxPeriods,
              minDistinctDays: r.minDistinctDays,
              blocks: r.blocks,
              active: true,
            },
            { isCreate: true }
          );
          copied += 1;
        } catch (err) {
          if (err instanceof ApiClientError && (err.status === 409 || err.status === 412)) {
            skipped += 1;
          } else {
            failed.push(`${r.subjectCode}: ${err instanceof Error ? err.message : "failed"}`);
          }
        }
      }
      return { copied, skipped, failed };
    },
    onSuccess: (res) => {
      setCopyResult(res);
      invalidateCurriculum();
      toast.notify({ title: `Copied ${res.copied} subject(s)${res.skipped ? `, skipped ${res.skipped} existing` : ""}`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const saveEligMut = useMutation({
    mutationFn: () =>
      curriculumApi.replaceTeacherEligibilities(
        selectedTeacherId,
        { eligibilities: eligDraft },
        edited?.etag ?? currentEligEtag
      ),
    onSuccess: (res) => {
      setActionError(null);
      queryClient.setQueryData(["school", schoolId, "teacher-elig", res.data.teacherId], res);
      if (res.data.teacherId === selectedTeacherId) {
        setEdit(null);
      }
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "coverage"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "candidates"] });
      toast.notify({ title: "Teacher eligibilities saved", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  function openAddRequirement(override: boolean) {
    setActionError(null);
    const existingIds = new Set(
      (override ? classCurrQuery.data?.data.requirements : stdReqsQuery.data?.items)?.map((r) => r.subjectId) ?? []
    );
    const nextSubject = activeSubjects.find((s) => !existingIds.has(s.id)) ?? activeSubjects[0];
    setReqSubjectId(nextSubject?.id ?? "");
    setReqIsOverride(override);
    setReqIsCreate(true);
    setReqEtag(null);
    setWeeklyPeriods("6");
    setDoubleBlocks("0");
    setDailyMax("");
    setMinDistinctDays("");
    setReqOpen(true);
  }

  async function openEditRequirement(r: EffectiveSubjectRequirementResponse, override: boolean) {
    setActionError(null);
    setReqSubjectId(r.subjectId);
    setReqIsOverride(override);
    setWeeklyPeriods(String(r.weeklyPeriods));
    setDoubleBlocks(String(r.doubleBlocks));
    setDailyMax(r.dailyMaxPeriods != null ? String(r.dailyMaxPeriods) : "");
    setMinDistinctDays(r.minDistinctDays != null ? String(r.minDistinctDays) : "");

    // If editing an inherited row at division scope, creating an override uses If-None-Match: *
    if (override && r.inherited) {
      setReqIsCreate(true);
      setReqEtag(null);
      setReqOpen(true);
      return;
    }
    try {
      const fresh = override
        ? await curriculumApi.getDivisionOverride(selectedYearId!, classSectionId, r.subjectId)
        : await curriculumApi.getStandardRequirement(selectedYearId!, standardId, r.subjectId);
      setReqIsCreate(false);
      setReqEtag(fresh.etag);
      setReqOpen(true);
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err : null);
    }
  }

  const displayedReqs = useMemo(
    () => (scope === "division" ? classCurrQuery.data?.data.requirements ?? [] : stdReqsQuery.data?.items ?? []),
    [scope, classCurrQuery.data, stdReqsQuery.data]
  );

  const totals = useMemo(() => {
    const reqs = displayedReqs.filter((r) => r.active);
    return {
      weekly: reqs.reduce((sum, r) => sum + r.weeklyPeriods, 0),
      singles: reqs.reduce((sum, r) => sum + r.singlePeriods, 0),
      doubles: reqs.reduce((sum, r) => sum + r.doubleBlocks, 0),
    };
  }, [displayedReqs]);

  const capacitySnap =
    scope === "division" ? classCurrQuery.data?.data : sampleClassCurrQuery.data?.data;

  function isEligSelected(subjectId: string, stdId: string | null) {
    return eligDraft.some(
      (e) =>
        e.subjectId === subjectId &&
        (e.standardId ?? null) === stdId &&
        (e.academicYearId ?? null) === null
    );
  }

  function toggleEligibility(subjectId: string) {
    const stdId = eligScopeStdId || null;
    if (isEligSelected(subjectId, stdId)) {
      setEligDraft((prev) =>
        prev.filter(
          (e) =>
            !(
              e.subjectId === subjectId &&
              (e.standardId ?? null) === stdId &&
              (e.academicYearId ?? null) === null
            )
        )
      );
    } else {
      setEligDraft((prev) => [
        ...prev,
        { subjectId, standardId: stdId, academicYearId: null },
      ]);
    }
  }

  const filteredEligSubjects = useMemo(() => {
    const q = eligSearch.trim().toLowerCase();
    return activeSubjects.filter(
      (s) => !q || `${s.code} ${s.name}`.toLowerCase().includes(q)
    );
  }, [activeSubjects, eligSearch]);

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<GraduationCap className="h-5 w-5" />}
        title="Create an academic year first"
        description="Curriculum requirements are scoped per academic year."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Curriculum &amp; eligibility
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Define weekly subject periods once per standard, override individual divisions when needed, and configure which teachers can teach each subject.
          </p>
        </div>
        <div className="flex gap-1 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] p-1">
          <button
            type="button"
            onClick={() => setTab("curriculum")}
            className={cn(
              "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer transition-colors",
              tab === "curriculum"
                ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
            )}
          >
            Curriculum
          </button>
          <button
            type="button"
            onClick={() => setTab("eligibility")}
            className={cn(
              "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer transition-colors",
              tab === "eligibility"
                ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
            )}
          >
            <UserCheck className="mr-1 inline h-3.5 w-3.5" /> Teacher eligibility
          </button>
        </div>
      </div>

      {actionError && (
        <ErrorPanel
          title={actionError.isStaleVersion ? "Version conflict (412)" : "Action failed"}
          message={actionError.message}
          correlationId={actionError.correlationId}
          onRetry={() => {
            setActionError(null);
            invalidateCurriculum();
          }}
        />
      )}

      {tab === "curriculum" ? (
        <>
          <Card className="p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2.5">
                <div className="flex rounded-lg border border-[var(--ism-border)] p-0.5">
                  <button
                    type="button"
                    onClick={() => setScope("standard")}
                    className={cn(
                      "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer",
                      scope === "standard" ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "text-[var(--ism-text-secondary)]"
                    )}
                  >
                    Standard default
                  </button>
                  <button
                    type="button"
                    onClick={() => setScope("division")}
                    className={cn(
                      "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer",
                      scope === "division" ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "text-[var(--ism-text-secondary)]"
                    )}
                  >
                    Division override
                  </button>
                </div>

                <select
                  aria-label="Select standard"
                  value={standardId}
                  onChange={(e) => setStandardId(e.target.value)}
                  className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
                >
                  {standards.map((s) => (
                    <option key={s.id} value={s.id}>{formatStandardLabel(s.name, s.code)}</option>
                  ))}
                </select>

                {scope === "division" && (
                  <select
                    aria-label="Select division"
                    value={classSectionId}
                    onChange={(e) => setClassSectionId(e.target.value)}
                    className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
                  >
                    {stdClasses.map((c) => (
                      <option key={c.id} value={c.id}>{c.displayName}</option>
                    ))}
                  </select>
                )}
              </div>

              <div className="flex flex-wrap gap-2">
                {scope === "standard" && standards.length > 1 && displayedReqs.length > 0 && (
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => {
                      setCopyResult(null);
                      const other = standards.find((s) => s.id !== standardId);
                      setCopyTargetStdId(other?.id ?? "");
                      setCopyOpen(true);
                    }}
                  >
                    <Copy className="h-3.5 w-3.5" /> Copy to standard
                  </Button>
                )}
                <ExcelActionsBar
                  scope="CURRICULUM"
                  title="Import curriculum from Excel"
                  description="Import weekly periods, singles, and double blocks for standards or divisions."
                  schoolId={schoolId}
                  academicYearId={selectedYearId || undefined}
                  requiresAcademicYear
                />
                <Button
                  size="sm"
                  disabled={activeSubjects.length === 0 || (scope === "standard" ? !standardId : !classSectionId)}
                  onClick={() => openAddRequirement(scope === "division")}
                >
                  <Plus className="h-4 w-4" /> {scope === "division" ? "Add override / subject" : "Add subject requirement"}
                </Button>
              </div>
            </div>

            {/* Live summary cards */}
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
              <div className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[12px] text-[var(--ism-text-muted)]">Required weekly</p>
                <p className="text-[22px] font-semibold tabular-nums text-[var(--ism-text)]">
                  {formatNumber(totals.weekly)}
                </p>
              </div>
              <div className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[12px] text-[var(--ism-text-muted)]">Lesson format</p>
                <p className="text-[16px] font-semibold tabular-nums text-[var(--ism-text)] mt-1">
                  {totals.singles} single{totals.singles === 1 ? "" : "s"}
                  {totals.doubles > 0 ? `, ${totals.doubles} double${totals.doubles === 1 ? "" : "s"}` : ""}
                </p>
              </div>
              <div className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[12px] text-[var(--ism-text-muted)]">
                  Weekly class capacity
                </p>
                <p className="text-[22px] font-semibold tabular-nums text-[var(--ism-primary-text)]">
                  {capacitySnap ? formatNumber(capacitySnap.effectiveAvailablePeriods) : "—"}
                </p>
              </div>
              <div className={cn(
                "rounded-lg border p-3",
                !calendarMissing && capacitySnap && capacitySnap.excessDemandPeriods > 0
                  ? "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)]"
                  : "border-[var(--ism-border)]"
              )}>
                <p className="text-[12px] text-[var(--ism-text-muted)]">Periods remaining</p>
                <p className={cn(
                  "text-[22px] font-semibold tabular-nums",
                  !calendarMissing && capacitySnap && capacitySnap.excessDemandPeriods > 0 ? "text-[var(--ism-danger)]" : "text-[var(--ism-text)]"
                )}>
                  {calendarMissing ? "Pending calendar" : capacitySnap
                    ? capacitySnap.excessDemandPeriods > 0
                      ? `-${capacitySnap.excessDemandPeriods} over`
                      : capacitySnap.remainingUnallocatedPeriods
                    : "—"}
                </p>
              </div>
            </div>

            {/* Visual Allocation Progress Bar + Subject Search */}
            {capacitySnap && capacitySnap.effectiveAvailablePeriods > 0 && (
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="min-w-[200px] flex-1 space-y-1">
                  <div className="flex items-center justify-between text-[12px] text-[var(--ism-text-secondary)] tabular-nums">
                    <span>Weekly allocation</span>
                    <span className="font-semibold text-[var(--ism-text)]">
                      {Math.min(100, Math.round((totals.weekly / capacitySnap.effectiveAvailablePeriods) * 100))}% ({totals.weekly}/{capacitySnap.effectiveAvailablePeriods})
                    </span>
                  </div>
                  <div className="h-2 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                    <div
                      className={cn(
                        "h-full rounded-full transition-all",
                        capacitySnap.excessDemandPeriods > 0 ? "bg-[var(--ism-danger)]" : totals.weekly === capacitySnap.effectiveAvailablePeriods ? "bg-[var(--ism-accent-mint)]" : "bg-[var(--ism-primary)]"
                      )}
                      style={{ width: `${Math.min(100, Math.round((totals.weekly / capacitySnap.effectiveAvailablePeriods) * 100))}%` }}
                    />
                  </div>
                </div>
                <Input
                  type="search"
                  aria-label="Filter subjects"
                  placeholder="Filter subjects…"
                  value={subjectSearch}
                  onChange={(e) => setSubjectSearch(e.target.value)}
                  className="h-9 w-56 text-[13px]"
                />
              </div>
            )}

            {calendarMissing && (
              <Link to="/app/calendar" className="underline">Set up the calendar to check weekly capacity and double periods</Link>
            )}
            {!calendarMissing && capacitySnap && capacitySnap.diagnostics.length > 0 && (
              <div className="space-y-1.5">
                {capacitySnap.diagnostics.map((d) => (
                  <div
                    key={`${d.code}-${d.message}`}
                    className={cn(
                      "flex items-start gap-2 rounded-lg border px-3 py-2 text-[13px]",
                      d.blocking
                        ? "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] text-[var(--ism-danger)]"
                        : "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] text-[var(--ism-text)]"
                    )}
                  >
                    <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
                    <span>{d.message}</span>
                  </div>
                ))}
              </div>
            )}

            {(scope === "division" ? classCurrQuery.isLoading : stdReqsQuery.isLoading) ? (
              <div className="space-y-2">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-11 w-full" />)}</div>
            ) : displayedReqs.length === 0 ? (
              <p className="py-8 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
                No curriculum requirements yet. Add subjects with weekly periods and optional double blocks.
              </p>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full min-w-[660px] text-left text-[13.5px]">
                  <thead>
                    <tr className="border-b border-[var(--ism-border)] text-[12px] font-medium text-[var(--ism-text-muted)]">
                      <th className="py-2.5 pr-4">Subject</th>
                      <th className="py-2.5 pr-4">Source</th>
                      <th className="py-2.5 pr-4">Weekly</th>
                      <th className="py-2.5 pr-4">Breakdown</th>
                      <th className="py-2.5 pr-4">Daily max / Min days</th>
                      <th className="py-2.5 text-right">Actions</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[var(--ism-border)]">
                    {displayedReqs
                      .filter((r) => {
                        const q = subjectSearch.trim().toLowerCase();
                        return !q || `${r.subjectName} ${r.subjectCode}`.toLowerCase().includes(q);
                      })
                      .map((r) => (
                      <tr key={r.id} className="hover:bg-[var(--ism-surface-muted)]/35">
                        <td className="py-3 pr-4">
                          <span className="inline-flex items-center gap-2 font-medium text-[var(--ism-text)]">
                            <span className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: r.subjectColorHex }} />
                            {r.subjectName}
                            {r.subjectCode && r.subjectName.toLowerCase() !== r.subjectCode.toLowerCase() && (
                              <span className="text-[11.5px] text-[var(--ism-text-muted)]">{r.subjectCode}</span>
                            )}
                          </span>
                        </td>
                        <td className="py-3 pr-4">
                          {r.source === "CLASS_OVERRIDE" ? (
                            <Badge tone="warning">Override</Badge>
                          ) : (
                            <Badge tone="info">{scope === "division" ? "Inherited" : "Standard"}</Badge>
                          )}
                          {r.weeklyPeriods === 0 && (
                            <Badge tone="neutral" className="ml-1.5">Opt-out (0)</Badge>
                          )}
                        </td>
                        <td className="py-3 pr-4 font-semibold tabular-nums">{r.weeklyPeriods}</td>
                        <td className="py-3 pr-4 tabular-nums text-[var(--ism-text-secondary)]">
                          {r.singlePeriods} single{r.singlePeriods === 1 ? "" : "s"}
                          {r.doubleBlocks > 0 ? ` + ${r.doubleBlocks} double${r.doubleBlocks === 1 ? "" : "s"}` : ""}
                        </td>
                        <td className="py-3 pr-4 tabular-nums text-[var(--ism-text-secondary)]">
                          {r.dailyMaxPeriods ?? "—"} / {r.minDistinctDays ?? "—"}
                        </td>
                        <td className="py-3 text-right">
                          <div className="inline-flex items-center gap-1">
                            <Button variant="ghost" size="sm" onClick={() => void openEditRequirement(r, scope === "division")}>
                              <Edit3 className="h-3.5 w-3.5" /> {scope === "division" && r.inherited ? "Override" : "Edit"}
                            </Button>
                            {scope === "division" && !r.inherited && (
                              <Button variant="ghost" size="sm" onClick={() => restoreInheritanceMut.mutate(r)}>
                                <RotateCcw className="h-3.5 w-3.5" /> Restore
                              </Button>
                            )}
                            {scope === "standard" && (
                              <Button variant="ghost" size="sm" onClick={() => deleteStdReqMut.mutate(r)}>
                                <Trash2 className="h-3.5 w-3.5 text-[var(--ism-danger)]" />
                              </Button>
                            )}
                          </div>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Card>
        </>
      ) : (
        /* Teacher Eligibility Tab */
        <Card className="p-5 space-y-4">
          <div className="flex flex-wrap items-end justify-between gap-3">
            <div className="flex flex-wrap items-end gap-3">
              <Field label="Teacher" htmlFor="elig-teacher">
                <select
                  id="elig-teacher"
                  value={selectedTeacherId}
                  disabled={saveEligMut.isPending}
                  onChange={(e) => {
                    if (edited && !window.confirm("Discard unsaved changes for this teacher?")) return;
                    setEdit(null);
                    setSelectedTeacherId(e.target.value);
                    setActionError(null);
                  }}
                  className="h-10 min-w-[240px] rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
                >
                  {currentTeachers.map((t) => (
                    <option key={t.id} value={t.id}>
                      {t.displayName} ({t.teacherCode}){t.isPrincipalProfile ? " — Principal" : ""}
                    </option>
                  ))}
                </select>
              </Field>
              <Field label="Scope" htmlFor="elig-scope">
                <select
                  id="elig-scope"
                  value={eligScopeStdId}
                  onChange={(e) => setEligScopeStdId(e.target.value)}
                  className="h-10 min-w-[180px] rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
                >
                  <option value="">All standards (school-wide)</option>
                  {standards.map((s) => (
                    <option key={s.id} value={s.id}>{s.name} only</option>
                  ))}
                </select>
              </Field>
              <Field label="Filter subjects" htmlFor="elig-search">
                <Input
                  id="elig-search"
                  value={eligSearch}
                  onChange={(e) => setEligSearch(e.target.value)}
                  placeholder="Search subjects…"
                  className="w-48"
                />
              </Field>
            </div>
            <Button
              size="sm"
              disabled={!edited || stale || !selectedTeacherId || !eligTeacherMatches || eligQuery.isFetching || !currentEligEtag || saveEligMut.isPending}
              onClick={() => saveEligMut.mutate()}
            >
              <Save className="h-4 w-4" /> {saveEligMut.isPending ? "Saving…" : "Save eligibilities"}
            </Button>
          </div>

          {edited && (
            <div role="status" className="flex items-center gap-3 text-sm">
              {stale ? "This teacher changed elsewhere. Review your edits before discarding and reloading." : "Unsaved changes for this teacher. Save before leaving."}
              <Button variant="outline" size="sm" disabled={saveEligMut.isPending}
                onClick={() => {
                  if (!window.confirm("Discard your unsaved eligibility changes?")) return;
                  setEdit(null);
                  setActionError(null);
                  void eligQuery.refetch();
                }}>Discard and reload</Button>
            </div>
          )}
          {eligQuery.isError && !edited ? (
            <Button variant="outline" onClick={() => void eligQuery.refetch()}>Could not load eligibility. Retry</Button>
          ) : !eligTeacherMatches || eligQuery.isLoading || eligQuery.isFetching ? (
            <Skeleton className="h-40 w-full" />
          ) : (
            <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-3">
              {filteredEligSubjects.map((s) => {
                const checked = isEligSelected(s.id, eligScopeStdId || null);
                const otherScopes = eligDraft.filter(
                  (e) => e.subjectId === s.id && (e.standardId ?? null) !== (eligScopeStdId || null)
                ).length;
                return (
                  <label
                    key={s.id}
                    className={cn(
                      "flex items-center justify-between gap-3 rounded-lg border p-3 cursor-pointer transition-colors",
                      checked
                        ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/45"
                        : "border-[var(--ism-border)] hover:bg-[var(--ism-surface-muted)]/35"
                    )}
                  >
                    <span className="flex items-center gap-2.5 min-w-0">
                      <input
                        type="checkbox"
                        disabled={!currentEligEtag || stale || saveEligMut.isPending}
                        checked={checked}
                        onChange={() => toggleEligibility(s.id)}
                      />
                      <span className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: s.colorHex }} />
                      <span className="truncate text-[13.5px] font-medium text-[var(--ism-text)]">
                        {s.name}
                        <span className="ml-1.5 text-[11.5px] text-[var(--ism-text-muted)]">
                          {s.code} · {formatCategoryLabel(s.category)}
                        </span>
                      </span>
                    </span>
                    {otherScopes > 0 && (
                      <Badge tone="neutral">{otherScopes} other</Badge>
                    )}
                  </label>
                );
              })}
            </div>
          )}

          <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
            Total configured eligibility rules for this teacher:{" "}
            <strong className="tabular-nums text-[var(--ism-text)]">{eligDraft.length}</strong>.
          </p>
        </Card>
      )}

      {/* Requirement Dialog */}
      <Dialog
        open={reqOpen}
        onClose={() => setReqOpen(false)}
        title={
          reqIsOverride
            ? reqIsCreate ? "Add division override" : "Edit division override"
            : reqIsCreate ? "Add standard requirement" : "Edit standard requirement"
        }
        description="Weekly periods must equal single periods + 2 × double blocks. Use 0 weekly periods to opt a division out of an inherited subject."
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            saveReqMut.mutate();
          }}
        >
          <Field label="Subject" htmlFor="req-subj" required>
            <select
              id="req-subj"
              value={reqSubjectId}
              onChange={(e) => setReqSubjectId(e.target.value)}
              disabled={!reqIsCreate}
              required
              className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
            >
              {activeSubjects.map((s) => (
                <option key={s.id} value={s.id}>{s.name} ({s.code})</option>
              ))}
            </select>
          </Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Weekly periods" htmlFor="req-weekly" required>
              <Input id="req-weekly" type="number" min={0} max={168} value={weeklyPeriods} onChange={(e) => setWeeklyPeriods(e.target.value)} required />
            </Field>
            <Field label="Mandatory double blocks" htmlFor="req-doubles" required>
              <Input id="req-doubles" type="number" min={0} max={84} value={doubleBlocks} onChange={(e) => setDoubleBlocks(e.target.value)} required />
            </Field>
          </div>
          <div className={cn(
            "rounded-lg border px-3 py-2 text-[13px]",
            blockCheck.valid
              ? "border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 text-[var(--ism-text)]"
              : "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] text-[var(--ism-danger)]"
          )}>
            {blockCheck.valid ? (
              <span>
                Derived breakdown: <strong>{blockCheck.singlePeriods}</strong> single(s) + <strong>{doubleBlocks}</strong> double block(s) = <strong>{weeklyPeriods}</strong> period(s)/week
              </span>
            ) : blockCheck.error}
          </div>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Daily max periods" htmlFor="req-dmax" hint="Optional">
              <Input id="req-dmax" type="number" min={1} max={24} value={dailyMax} onChange={(e) => setDailyMax(e.target.value)} />
            </Field>
            <Field label="Min distinct days" htmlFor="req-mdays" hint="Optional">
              <Input id="req-mdays" type="number" min={1} max={7} value={minDistinctDays} onChange={(e) => setMinDistinctDays(e.target.value)} />
            </Field>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={() => setReqOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={!blockCheck.valid || saveReqMut.isPending}>
              {saveReqMut.isPending ? "Saving…" : "Save requirement"}
            </Button>
          </div>
        </form>
      </Dialog>

      {/* Copy Curriculum Dialog */}
      <Dialog
        open={copyOpen}
        onClose={() => setCopyOpen(false)}
        title="Copy curriculum to another standard"
        description="Creates missing requirements on the target standard. Existing entries are skipped without overwriting."
      >
        <div className="space-y-4">
          <Field label="Target standard" htmlFor="copy-target">
            <select
              id="copy-target"
              value={copyTargetStdId}
              onChange={(e) => setCopyTargetStdId(e.target.value)}
              className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
            >
              {standards.filter((s) => s.id !== standardId).map((s) => (
                <option key={s.id} value={s.id}>{s.name} ({s.code})</option>
              ))}
            </select>
          </Field>
          {copyResult && (
            <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 p-3 text-[13px] space-y-1">
              <p>Copied: <strong>{copyResult.copied}</strong> · Skipped existing: <strong>{copyResult.skipped}</strong></p>
              {copyResult.failed.length > 0 && (
                <p className="text-[var(--ism-danger)]">Failed: {copyResult.failed.join("; ")}</p>
              )}
            </div>
          )}
          <div className="flex justify-end gap-2">
            <Button variant="outline" onClick={() => setCopyOpen(false)}>Close</Button>
            <Button disabled={!copyTargetStdId || copyMut.isPending} onClick={() => copyMut.mutate()}>
              {copyMut.isPending ? "Copying…" : "Copy subjects"}
            </Button>
          </div>
        </div>
      </Dialog>
    </div>
  );
}
