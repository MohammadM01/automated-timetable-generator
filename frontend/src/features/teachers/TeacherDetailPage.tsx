import { useEffect, useMemo, useState } from "react";
import { Link, useNavigate, useOutletContext, useParams } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertCircle,
  ArrowLeft,
  CalendarClock,
  CheckCircle2,
  Lock,
  RefreshCw,
  Save,
  ShieldCheck,
  Undo2,
  UserCheck,
  UserMinus,
  UserPlus,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import { useAuth } from "../auth/AuthProvider";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import type { AppShellContext } from "../../app/layouts/AppShell";
import type {
  AvailabilityGridDayDto,
  AvailabilityState,
  DayUnavailabilityDto,
  EmploymentType,
  PreferenceType,
  TeacherSlotPreferenceDto,
} from "../../types/api";
import { schoolApi } from "../school/schoolApi";
import { DAY_NAMES } from "../calendar/calendarHelpers";
import { teachersApi } from "./teachersApi";

type DetailTab = "general" | "workload" | "availability";

export function buildSparseAvailabilityPayload(
  dayPrefs: Record<number, { type: PreferenceType; reason: string }>,
  slotPrefs: Record<string, { type: PreferenceType; reason: string }>
): { unavailableDays: DayUnavailabilityDto[]; preferences: TeacherSlotPreferenceDto[] } {
  const unavailableDays: DayUnavailabilityDto[] = Object.entries(dayPrefs)
    .map(([dow, v]) => ({
      dayOfWeek: Number(dow),
      preferenceType: v.type,
      reason: v.reason.trim() || null,
    }))
    .sort((a, b) => a.dayOfWeek - b.dayOfWeek);

  const preferences: TeacherSlotPreferenceDto[] = Object.entries(slotPrefs)
    .map(([timeSlotId, v]) => ({
      timeSlotId,
      preferenceType: v.type,
      reason: v.reason.trim() || null,
    }))
    .sort((a, b) => a.timeSlotId.localeCompare(b.timeSlotId));

  return { unavailableDays, preferences };
}

function stateBadgeClass(state: AvailabilityState, isSelected: boolean): string {
  const ring = isSelected ? " ring-2 ring-[var(--ism-primary)] ring-offset-1 ring-offset-[var(--ism-surface)]" : "";
  switch (state) {
    case "UNAVAILABLE":
      return `border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] text-[var(--ism-danger)]${ring}`;
    case "ADMIN_FREE_REQUIRED":
      return `border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] text-[var(--ism-warning)]${ring}`;
    case "PREFERRED":
      return `border-[var(--ism-success-border)] bg-[var(--ism-success-bg)] text-[var(--ism-success)]${ring}`;
    default:
      return `border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text-secondary)] hover:border-[var(--ism-border-strong)]${ring}`;
  }
}

function shortStateLabel(state: AvailabilityState): string {
  switch (state) {
    case "UNAVAILABLE":
      return "Unavail.";
    case "ADMIN_FREE_REQUIRED":
      return "Admin free";
    case "PREFERRED":
      return "Preferred";
    default:
      return "Available";
  }
}

export default function TeacherDetailPage({ principalMode = false }: { principalMode?: boolean }) {
  const { teacherId: routeTeacherId } = useParams<{ teacherId: string }>();
  const navigate = useNavigate();
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, years, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const { notify } = useToast();

  const [tab, setTab] = useState<DetailTab>(principalMode ? "workload" : "general");

  // Ensure academic years are loaded
  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => schoolApi.listYears(signal),
    enabled: Boolean(schoolId),
  });
  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
      const active = yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0];
      setSelectedYearId(active.id);
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const selectedYear = (yearsQuery.data ?? years).find((y) => y.id === selectedYearId) ?? null;
  const isArchived = selectedYear?.status === "ARCHIVED";

  // Resolve Principal Profile when on /app/teachers/principal
  const principalQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "principal-profile"],
    queryFn: ({ signal }) => teachersApi.getPrincipalProfile(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId && principalMode),
  });

  const effectiveTeacherId = principalMode
    ? principalQuery.data?.teacherId ?? null
    : routeTeacherId ?? null;

  // Teacher General Record
  const teacherQuery = useQuery({
    queryKey: ["school", schoolId, "teacher", effectiveTeacherId],
    queryFn: ({ signal }) => teachersApi.getTeacher(effectiveTeacherId!, signal),
    enabled: Boolean(schoolId && effectiveTeacherId),
  });

  const [displayName, setDisplayName] = useState("");
  const [teacherCode, setTeacherCode] = useState("");
  const [employmentType, setEmploymentType] = useState<EmploymentType>("FULL_TIME");
  const [teacherEtag, setTeacherEtag] = useState<string | null>(null);
  const [generalDirty, setGeneralDirty] = useState(false);
  const [generalError, setGeneralError] = useState<ApiClientError | null>(null);

  useEffect(() => {
    setGeneralDirty(false);
    setGeneralError(null);
  }, [effectiveTeacherId]);

  useEffect(() => {
    if (teacherQuery.data && !generalDirty) {
      const t = teacherQuery.data.data;
      setDisplayName(t.displayName);
      setTeacherCode(t.teacherCode ?? "");
      setEmploymentType(t.employmentType);
      setTeacherEtag(teacherQuery.data.etag);
    }
  }, [teacherQuery.data, generalDirty]);

  const saveGeneralMut = useMutation({
    mutationFn: () =>
      teachersApi.updateTeacher(
        effectiveTeacherId!,
        {
          displayName: displayName.trim(),
          teacherCode: teacherCode.trim() || null,
          employmentType,
        },
        teacherEtag
      ),
    onSuccess: (res) => {
      setTeacherEtag(res.etag);
      setGeneralDirty(false);
      setGeneralError(null);
      queryClient.setQueryData(["school", schoolId, "teacher", effectiveTeacherId], res);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "teachers"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "teachers-count"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "coverage"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "substitutions-workload"] });
      notify({ tone: "success", title: "Teacher profile updated" });
    },
    onError: (err) => setGeneralError(err instanceof ApiClientError ? err : null),
  });

  const toggleActiveMut = useMutation({
    mutationFn: () =>
      teachersApi.updateTeacher(
        effectiveTeacherId!,
        { active: !(teacherQuery.data?.data.active ?? true) },
        teacherEtag
      ),
    onSuccess: (res) => {
      setTeacherEtag(res.etag);
      queryClient.setQueryData(["school", schoolId, "teacher", effectiveTeacherId], res);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({
        tone: "success",
        title: res.data.active ? "Teacher reactivated" : "Teacher deactivated",
        description: "Teacher history and past schedules remain intact.",
      });
    },
    onError: (err) => setGeneralError(err instanceof ApiClientError ? err : null),
  });

  // Workload Policy & Summary
  const policyQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "teacher", effectiveTeacherId, "workload-policy"],
    queryFn: ({ signal }) => teachersApi.getWorkloadPolicy(selectedYearId!, effectiveTeacherId!, signal),
    enabled: Boolean(schoolId && selectedYearId && effectiveTeacherId),
  });

  const summaryQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "teacher", effectiveTeacherId, "workload-summary"],
    queryFn: ({ signal }) => teachersApi.getWorkloadSummary(selectedYearId!, effectiveTeacherId!, signal),
    enabled: Boolean(schoolId && selectedYearId && effectiveTeacherId),
  });

  const [teachingEnabled, setTeachingEnabled] = useState(true);
  const [maxDaily, setMaxDaily] = useState("6");
  const [maxWeekly, setMaxWeekly] = useState("30");
  const [exactTarget, setExactTarget] = useState("");
  const [preferredTarget, setPreferredTarget] = useState("");
  const [minFreeDay, setMinFreeDay] = useState("");
  const [minFreeWeek, setMinFreeWeek] = useState("");
  const [maxConsec, setMaxConsec] = useState("");
  const [policyEtag, setPolicyEtag] = useState<string | null>(null);
  const [policyDirty, setPolicyDirty] = useState(false);
  const [policyError, setPolicyError] = useState<ApiClientError | null>(null);

  useEffect(() => {
    setPolicyDirty(false);
    setPolicyError(null);
  }, [selectedYearId, effectiveTeacherId]);

  useEffect(() => {
    if (policyQuery.data && !policyDirty) {
      const p = policyQuery.data.data;
      setTeachingEnabled(p.configured ? p.teachingEnabled : !principalMode);
      setMaxDaily(String(p.configured ? p.maxDailyPeriods : principalMode ? 2 : 6));
      setMaxWeekly(String(p.configured ? p.maxWeeklyPeriods : principalMode ? 7 : 30));
      setExactTarget(p.exactWeeklyTarget != null ? String(p.exactWeeklyTarget) : "");
      setPreferredTarget(p.preferredWeeklyTarget != null ? String(p.preferredWeeklyTarget) : "");
      setMinFreeDay(p.minFreePeriodsPerDay != null ? String(p.minFreePeriodsPerDay) : "");
      setMinFreeWeek(p.minFreePeriodsPerWeek != null ? String(p.minFreePeriodsPerWeek) : "");
      setMaxConsec(p.maxConsecutivePeriods != null ? String(p.maxConsecutivePeriods) : "");
      setPolicyEtag(policyQuery.data.etag);
    }
  }, [policyQuery.data, policyDirty, principalMode]);

  const savePolicyMut = useMutation({
    mutationFn: () => {
      const body = {
        teachingEnabled,
        maxDailyPeriods: teachingEnabled ? Number(maxDaily) : 0,
        maxWeeklyPeriods: teachingEnabled ? Number(maxWeekly) : 0,
        exactWeeklyTarget: teachingEnabled && exactTarget.trim() !== "" ? Number(exactTarget) : null,
        preferredWeeklyTarget: teachingEnabled && preferredTarget.trim() !== "" ? Number(preferredTarget) : null,
        minFreePeriodsPerDay: teachingEnabled && minFreeDay.trim() !== "" ? Number(minFreeDay) : null,
        minFreePeriodsPerWeek: teachingEnabled && minFreeWeek.trim() !== "" ? Number(minFreeWeek) : null,
        maxConsecutivePeriods: teachingEnabled && maxConsec.trim() !== "" ? Number(maxConsec) : null,
      };
      return teachersApi.upsertWorkloadPolicy(selectedYearId!, effectiveTeacherId!, body, policyEtag);
    },
    onSuccess: (res) => {
      setPolicyEtag(res.etag);
      setPolicyDirty(false);
      setPolicyError(null);
      queryClient.setQueryData(
        ["school", schoolId, "year", selectedYearId, "teacher", effectiveTeacherId, "workload-policy"],
        res
      );
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "teacher", effectiveTeacherId, "workload-summary"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "coverage"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "principal-profile"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      notify({
        tone: "success",
        title: "Workload policy saved",
        description: `Effective weekly upper bound: ${res.data.effectiveWeeklyUpperBound} periods.`,
      });
    },
    onError: (err) => setPolicyError(err instanceof ApiClientError ? err : null),
  });

  // First-time Principal Profile creation (when principalMode && !teacherId yet)
  const [initTeaching, setInitTeaching] = useState(true);
  const [initDaily, setInitDaily] = useState("2");
  const [initWeekly, setInitWeekly] = useState("7");
  const [initError, setInitError] = useState<string | null>(null);
  const initPrincipalMut = useMutation({
    mutationFn: () =>
      teachersApi.upsertPrincipalProfile(selectedYearId!, {
        teachingEnabled: initTeaching,
        workloadPolicy: {
          teachingEnabled: initTeaching,
          maxDailyPeriods: initTeaching ? Number(initDaily) : 0,
          maxWeeklyPeriods: initTeaching ? Number(initWeekly) : 0,
        },
        unavailableDays: [],
        availability: [],
      }),
    onSuccess: (res) => {
      setInitError(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({ tone: "success", title: "Principal teaching profile created" });
      if (res.teacherId && !principalMode) navigate(`/app/teachers/${res.teacherId}`);
    },
    onError: (err) => setInitError(err instanceof ApiClientError ? err.message : "Could not save profile."),
  });

  // Availability (Sparse)
  const availQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "teacher", effectiveTeacherId, "availability"],
    queryFn: ({ signal }) => teachersApi.getAvailability(selectedYearId!, effectiveTeacherId!, signal),
    enabled: Boolean(schoolId && selectedYearId && effectiveTeacherId),
  });

  const [dayPrefs, setDayPrefs] = useState<Record<number, { type: PreferenceType; reason: string }>>({});
  const [slotPrefs, setSlotPrefs] = useState<Record<string, { type: PreferenceType; reason: string }>>({});
  const [availEtag, setAvailEtag] = useState<string | null>(null);
  const [availDirty, setAvailDirty] = useState(false);
  const [availError, setAvailError] = useState<ApiClientError | null>(null);
  const [selectedSlots, setSelectedSlots] = useState<string[]>([]);
  const [bulkReason, setBulkReason] = useState("");
  const [mobileDow, setMobileDow] = useState<number>(1);

  useEffect(() => {
    setAvailDirty(false);
    setAvailError(null);
    setSelectedSlots([]);
  }, [selectedYearId, effectiveTeacherId]);

  useEffect(() => {
    if (availQuery.data && !availDirty) {
      const nextDays: Record<number, { type: PreferenceType; reason: string }> = {};
      for (const d of availQuery.data.data.unavailableDays) {
        nextDays[d.dayOfWeek] = { type: d.preferenceType, reason: d.reason ?? "" };
      }
      const nextSlots: Record<string, { type: PreferenceType; reason: string }> = {};
      for (const p of availQuery.data.data.preferences) {
        nextSlots[p.timeSlotId] = { type: p.preferenceType, reason: p.reason ?? "" };
      }
      setDayPrefs(nextDays);
      setSlotPrefs(nextSlots);
      setAvailEtag(availQuery.data.etag);
      const firstWorking = availQuery.data.data.grid.find((d) => d.workingDay)?.dayOfWeek ?? 1;
      setMobileDow((cur) =>
        availQuery.data!.data.grid.some((d) => d.workingDay && d.dayOfWeek === cur) ? cur : firstWorking
      );
    }
  }, [availQuery.data, availDirty]);

  const saveAvailMut = useMutation({
    mutationFn: () => {
      const payload = buildSparseAvailabilityPayload(dayPrefs, slotPrefs);
      return teachersApi.replaceAvailability(selectedYearId!, effectiveTeacherId!, payload, availEtag);
    },
    onSuccess: (res) => {
      setAvailEtag(res.etag);
      setAvailDirty(false);
      setAvailError(null);
      setSelectedSlots([]);
      queryClient.setQueryData(
        ["school", schoolId, "year", selectedYearId, "teacher", effectiveTeacherId, "availability"],
        res
      );
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "teacher", effectiveTeacherId] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "teacher", effectiveTeacherId, "workload-summary"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "coverage"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      notify({
        tone: "success",
        title: "Availability saved",
        description: `${res.data.unavailableDays.length} whole-day and ${res.data.preferences.length} slot rule(s) stored.`,
      });
    },
    onError: (err) => setAvailError(err instanceof ApiClientError ? err : null),
  });

  function applyStateToSelected(state: AvailabilityState) {
    if (isArchived || selectedSlots.length === 0) return;
    setSlotPrefs((prev) => {
      const next = { ...prev };
      for (const sid of selectedSlots) {
        if (state === "AVAILABLE") {
          delete next[sid];
        } else {
          next[sid] = { type: state, reason: bulkReason };
        }
      }
      return next;
    });
    setAvailDirty(true);
    setAvailError(null);
    setSelectedSlots([]);
  }

  function setWholeDay(dow: number, value: AvailabilityState) {
    if (isArchived) return;
    setDayPrefs((prev) => {
      const next = { ...prev };
      if (value === "AVAILABLE") {
        delete next[dow];
      } else {
        next[dow] = { type: value, reason: prev[dow]?.reason ?? "" };
      }
      return next;
    });
    setAvailDirty(true);
    setAvailError(null);
  }

  function toggleSlotSelection(slotId: string) {
    if (isArchived) return;
    setSelectedSlots((prev) =>
      prev.includes(slotId) ? prev.filter((id) => id !== slotId) : [...prev, slotId]
    );
  }

  const workingGridDays: AvailabilityGridDayDto[] = useMemo(
    () => (availQuery.data?.data.grid ?? []).filter((d) => d.workingDay),
    [availQuery.data]
  );

  const effectiveSlotState = (dow: number, slotId: string): AvailabilityState => {
    const whole = dayPrefs[dow]?.type;
    if (whole === "UNAVAILABLE" || whole === "ADMIN_FREE_REQUIRED") return whole;
    return slotPrefs[slotId]?.type ?? "AVAILABLE";
  };

  // Unsaved changes guard
  const anyDirty = generalDirty || policyDirty || availDirty;
  useEffect(() => {
    if (!anyDirty) return undefined;
    const handler = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = "";
    };
    window.addEventListener("beforeunload", handler);
    return () => window.removeEventListener("beforeunload", handler);
  }, [anyDirty]);

  // Empty academic year state
  if (!yearsQuery.isLoading && !selectedYear && principalMode) {
    return (
      <div className="space-y-6">
        <Link to="/app/teachers" className="inline-flex items-center gap-1.5 text-[13px] text-[var(--ism-text-secondary)]">
          <ArrowLeft className="h-3.5 w-3.5" /> Back to teachers
        </Link>
        <EmptyState
          icon={<CalendarClock className="h-5 w-5" />}
          title="Create an academic year first"
          description="Your principal teaching profile is configured per academic year."
          action={<Link to="/app/school-settings"><Button variant="primary" size="sm">Go to school settings</Button></Link>}
        />
      </div>
    );
  }

  // First-time Principal Profile setup if no teacher record exists yet
  if (principalMode && !principalQuery.isLoading && !effectiveTeacherId && selectedYear) {
    return (
      <div className="space-y-6">
        <Link to="/app/teachers" className="inline-flex items-center gap-1.5 text-[13px] text-[var(--ism-text-secondary)]">
          <ArrowLeft className="h-3.5 w-3.5" /> Back to teachers
        </Link>
        <Card className="max-w-xl p-6 space-y-5">
          <div className="flex items-start gap-3">
            <div className="inline-flex h-10 w-10 items-center justify-center rounded-xl bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]">
              <UserCheck className="h-5 w-5" />
            </div>
            <div>
              <h1 className="text-[22px] font-semibold tracking-[-0.025em]">Configure principal teaching profile</h1>
              <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
                Academic year {selectedYear.label}. Creates one unified teacher profile linked to your principal account — no duplicate staff entry.
              </p>
            </div>
          </div>

          {initError && (
            <div role="alert" className="flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
              <span>{initError}</span>
            </div>
          )}

          <div className="grid gap-2.5 sm:grid-cols-2">
            <button
              type="button"
              aria-pressed={initTeaching}
              onClick={() => setInitTeaching(true)}
              className={cn(
                "rounded-xl border p-3.5 text-left cursor-pointer",
                initTeaching
                  ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/50"
                  : "border-[var(--ism-border)]"
              )}
            >
              <p className="text-[13.5px] font-semibold">I will teach classes</p>
              <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">Set daily and weekly caps.</p>
            </button>
            <button
              type="button"
              aria-pressed={!initTeaching}
              onClick={() => setInitTeaching(false)}
              className={cn(
                "rounded-xl border p-3.5 text-left cursor-pointer",
                !initTeaching
                  ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/50"
                  : "border-[var(--ism-border)]"
              )}
            >
              <p className="text-[13.5px] font-semibold">Administration only</p>
              <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">0 teaching periods.</p>
            </button>
          </div>

          {initTeaching && (
            <div className="grid gap-3 sm:grid-cols-2">
              <Field label="Max daily periods" htmlFor="pp-daily" required>
                <Input id="pp-daily" type="number" min={1} max={24} value={initDaily} onChange={(e) => setInitDaily(e.target.value)} />
              </Field>
              <Field label="Max weekly periods" htmlFor="pp-weekly" required>
                <Input id="pp-weekly" type="number" min={1} max={168} value={initWeekly} onChange={(e) => setInitWeekly(e.target.value)} />
              </Field>
            </div>
          )}

          <Button
            variant="primary"
            size="sm"
            disabled={isArchived}
            loading={initPrincipalMut.isPending}
            onClick={() => initPrincipalMut.mutate()}
          >
            <Save className="h-3.5 w-3.5" /> Save principal profile
          </Button>
        </Card>
      </div>
    );
  }

  const teacher = teacherQuery.data?.data;
  const summary = summaryQuery.data;
  const isPrincipal = principalMode || Boolean(teacher?.isPrincipalProfile);

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <Link
            to="/app/teachers"
            className="inline-flex items-center gap-1.5 text-[13px] font-medium text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
          >
            <ArrowLeft className="h-3.5 w-3.5" /> Back to teachers
          </Link>
          <div className="mt-1.5 flex flex-wrap items-center gap-2.5">
            <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
              {teacher?.displayName ?? (principalMode ? "Principal profile" : "Teacher")}
            </h1>
            {isPrincipal && <Badge tone="brand"><UserCheck className="h-3 w-3" /> Principal</Badge>}
            {teacher && (
              <Badge tone={teacher.active ? "success" : "neutral"}>
                {teacher.active ? "Active" : "Inactive"}
              </Badge>
            )}
          </div>
          {teacher?.teacherCode && (
            <p className="mt-1 text-[12.5px] text-[var(--ism-text-secondary)]">
              Code: {teacher.teacherCode}
            </p>
          )}
        </div>
        <div className="flex flex-wrap gap-2">
          <ExcelActionsBar
            scope={tab === "workload" ? "WORKLOAD" : tab === "availability" ? "AVAILABILITY" : "ELIGIBILITY"}
            title={
              tab === "workload"
                ? "Import teacher workload from Excel"
                : tab === "availability"
                ? "Import teacher availability from Excel"
                : "Import teacher eligibility from Excel"
            }
            description={
              tab === "workload"
                ? "Bulk update daily, weekly, free-period, and consecutive limits."
                : tab === "availability"
                ? "Bulk import unavailable, avoided, preferred, or admin-free slots."
                : "Bulk import subject and standard eligibility mappings."
            }
            schoolId={schoolId}
            academicYearId={selectedYearId || undefined}
            requiresAcademicYear
          />
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              setGeneralDirty(false);
              setPolicyDirty(false);
              setAvailDirty(false);
              void teacherQuery.refetch();
              void policyQuery.refetch();
              void summaryQuery.refetch();
              void availQuery.refetch();
            }}
          >
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </Button>
        </div>
      </div>

      {isPrincipal && (
        <div className="flex items-start gap-2.5 rounded-xl border border-[var(--ism-primary)]/25 bg-[var(--ism-primary-soft)]/45 p-4 text-[13px] text-[var(--ism-text-secondary)]">
          <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-primary-text)]" />
          <span>
            This is the <strong className="text-[var(--ism-text)]">unified principal teaching profile</strong>.
            Updating workload or marking admin-free periods here applies directly to the principal&rsquo;s single teacher identity.
          </span>
        </div>
      )}

      {isArchived && (
        <div className="flex items-start gap-2.5 rounded-xl border border-[var(--ism-border-strong)] bg-[var(--ism-surface-muted)]/65 p-4 text-[13px] text-[var(--ism-text-secondary)]">
          <Lock className="mt-0.5 h-4 w-4 shrink-0" />
          <span>
            Academic year <strong className="text-[var(--ism-text)]">{selectedYear?.label}</strong> is archived.
            Workload policy and availability are read-only for this year.
          </span>
        </div>
      )}

      {/* Tabs */}
      <div role="tablist" aria-label="Teacher sections" className="flex gap-1 overflow-x-auto border-b border-[var(--ism-border)]">
        {([
          { id: "general", label: "General" },
          { id: "workload", label: "Workload policy" },
          { id: "availability", label: "Availability" },
        ] as Array<{ id: DetailTab; label: string }>).map((t) => (
          <button
            key={t.id}
            role="tab"
            type="button"
            aria-selected={tab === t.id}
            onClick={() => setTab(t.id)}
            className={cn(
              "whitespace-nowrap border-b-2 px-4 py-2.5 text-[13.5px] font-medium transition-colors cursor-pointer",
              tab === t.id
                ? "border-[var(--ism-primary)] text-[var(--ism-primary-text)]"
                : "border-transparent text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
            )}
          >
            {t.label}
          </button>
        ))}
      </div>

      {/* ===== TAB 1: GENERAL ===== */}
      {tab === "general" && (
        <Card className="max-w-2xl p-5 sm:p-6 space-y-5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-[17px] font-semibold">Profile details</h2>
            {teacherEtag && <Badge tone="neutral">{teacherEtag.replace(/"/g, "")}</Badge>}
          </div>

          {generalError && (
            <ErrorPanel
              title={generalError.isStaleVersion ? "Teacher changed in another tab" : "Could not update teacher"}
              message={generalError.message}
              correlationId={generalError.correlationId}
              onRetry={() => {
                setGeneralDirty(false);
                setGeneralError(null);
                void teacherQuery.refetch();
              }}
            />
          )}

          {teacherQuery.isLoading ? (
            <div className="space-y-3">
              <Skeleton className="h-10 w-full" />
              <Skeleton className="h-10 w-full" />
            </div>
          ) : (
            <form
              className="space-y-4"
              onSubmit={(e) => {
                e.preventDefault();
                saveGeneralMut.mutate();
              }}
            >
              <Field label="Display name" htmlFor="td-name" required>
                <Input
                  id="td-name"
                  value={displayName}
                  maxLength={120}
                  onChange={(e) => { setDisplayName(e.target.value); setGeneralDirty(true); }}
                />
              </Field>
              <div className="grid gap-4 sm:grid-cols-2">
                <Field label="Teacher code" htmlFor="td-code">
                  <Input
                    id="td-code"
                    value={teacherCode}
                    maxLength={32}
                    onChange={(e) => { setTeacherCode(e.target.value); setGeneralDirty(true); }}
                  />
                </Field>
                <Field label="Employment type" htmlFor="td-emp">
                  <select
                    id="td-emp"
                    value={employmentType}
                    onChange={(e) => { setEmploymentType(e.target.value as EmploymentType); setGeneralDirty(true); }}
                    className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
                  >
                    <option value="FULL_TIME">Full-time</option>
                    <option value="PART_TIME">Part-time</option>
                    <option value="VISITING">Visiting</option>
                  </select>
                </Field>
              </div>
              <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-[var(--ism-border)]">
                <div className="flex flex-wrap items-center gap-2">
                  <Button type="submit" variant="primary" size="sm" disabled={!generalDirty} loading={saveGeneralMut.isPending}>
                    <Save className="h-3.5 w-3.5" /> Save profile
                  </Button>
                  <Button type="button" variant="outline" size="sm" disabled={!generalDirty} onClick={() => setGeneralDirty(false)}>
                    <Undo2 className="h-3.5 w-3.5" /> Reset
                  </Button>
                </div>
                {teacher && (
                  <Button
                    type="button"
                    variant={teacher.active ? "ghost" : "outline"}
                    size="sm"
                    loading={toggleActiveMut.isPending}
                    onClick={() => toggleActiveMut.mutate()}
                  >
                    {teacher.active ? (
                      <><UserMinus className="h-3.5 w-3.5" /> Deactivate</>
                    ) : (
                      <><UserPlus className="h-3.5 w-3.5" /> Reactivate</>
                    )}
                  </Button>
                )}
              </div>
            </form>
          )}
        </Card>
      )}

      {/* ===== TAB 2: WORKLOAD POLICY ===== */}
      {tab === "workload" && (
        <div className="grid gap-5 lg:grid-cols-[1.15fr_0.85fr]">
          <Card className="p-5 sm:p-6 space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <h2 className="text-[17px] font-semibold">Workload policy</h2>
                <p className="text-[13px] text-[var(--ism-text-secondary)]">
                  Academic year {selectedYear?.label ?? "—"}
                </p>
              </div>
              {policyEtag && <Badge tone="neutral">{policyEtag.replace(/"/g, "")}</Badge>}
            </div>

            <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 p-3.5 text-[12.5px] leading-relaxed text-[var(--ism-text-secondary)] space-y-1">
              <p><strong className="text-[var(--ism-text)]">Maximum</strong> caps are hard limits. <strong className="text-[var(--ism-text)]">Exact target</strong> requires that exact load. <strong className="text-[var(--ism-text)]">Preferred</strong> is a soft goal.</p>
              <p><strong className="text-[var(--ism-text)]">Min free periods</strong> reserves open slots per day/week and directly lowers the backend-computed effective upper bound.</p>
            </div>

            {policyError && (
              <ErrorPanel
                title={policyError.isStaleVersion ? "Workload policy changed in another tab" : "Could not save workload policy"}
                message={policyError.message}
                correlationId={policyError.correlationId}
                onRetry={() => {
                  setPolicyDirty(false);
                  setPolicyError(null);
                  void policyQuery.refetch();
                }}
              />
            )}

            <form
              className="space-y-4"
              onSubmit={(e) => {
                e.preventDefault();
                savePolicyMut.mutate();
              }}
            >
              <label className="inline-flex items-center gap-2.5 text-[13.5px] font-medium cursor-pointer">
                <input
                  type="checkbox"
                  disabled={isArchived}
                  checked={teachingEnabled}
                  onChange={(e) => { setTeachingEnabled(e.target.checked); setPolicyDirty(true); }}
                  className="h-4 w-4 rounded accent-[var(--ism-primary)]"
                />
                Teaching enabled for this academic year
              </label>

              {teachingEnabled && (
                <div className="grid gap-4 sm:grid-cols-2">
                  <Field label="Max daily periods" htmlFor="wp-max-day" required>
                    <Input id="wp-max-day" type="number" min={0} max={24} disabled={isArchived} value={maxDaily} onChange={(e) => { setMaxDaily(e.target.value); setPolicyDirty(true); }} />
                  </Field>
                  <Field label="Max weekly periods" htmlFor="wp-max-wk" required>
                    <Input id="wp-max-wk" type="number" min={0} max={168} disabled={isArchived} value={maxWeekly} onChange={(e) => { setMaxWeekly(e.target.value); setPolicyDirty(true); }} />
                  </Field>
                  <Field label="Exact weekly target (optional)" htmlFor="wp-exact">
                    <Input id="wp-exact" type="number" min={0} max={168} disabled={isArchived} placeholder="Flexible" value={exactTarget} onChange={(e) => { setExactTarget(e.target.value); setPolicyDirty(true); }} />
                  </Field>
                  <Field label="Preferred weekly load (optional)" htmlFor="wp-pref">
                    <Input id="wp-pref" type="number" min={0} max={168} disabled={isArchived} placeholder="Soft goal" value={preferredTarget} onChange={(e) => { setPreferredTarget(e.target.value); setPolicyDirty(true); }} />
                  </Field>
                  <Field label="Min free periods / day" htmlFor="wp-free-day">
                    <Input id="wp-free-day" type="number" min={0} max={24} disabled={isArchived} placeholder="0" value={minFreeDay} onChange={(e) => { setMinFreeDay(e.target.value); setPolicyDirty(true); }} />
                  </Field>
                  <Field label="Min free periods / week" htmlFor="wp-free-wk">
                    <Input id="wp-free-wk" type="number" min={0} max={168} disabled={isArchived} placeholder="0" value={minFreeWeek} onChange={(e) => { setMinFreeWeek(e.target.value); setPolicyDirty(true); }} />
                  </Field>
                  <Field label="Max consecutive periods" htmlFor="wp-consec" hint="Leave blank to use school default.">
                    <Input id="wp-consec" type="number" min={1} max={24} disabled={isArchived} placeholder="School default" value={maxConsec} onChange={(e) => { setMaxConsec(e.target.value); setPolicyDirty(true); }} />
                  </Field>
                </div>
              )}

              {!isArchived && (
                <div className="flex flex-wrap items-center gap-2 pt-2">
                  <Button type="submit" variant="primary" size="sm" disabled={!policyDirty && Boolean(policyQuery.data?.data.configured)} loading={savePolicyMut.isPending}>
                    <Save className="h-3.5 w-3.5" /> Save workload policy
                  </Button>
                  <Button type="button" variant="outline" size="sm" disabled={!policyDirty} onClick={() => { setPolicyDirty(false); setPolicyError(null); }}>
                    <Undo2 className="h-3.5 w-3.5" /> Reset
                  </Button>
                </div>
              )}
            </form>
          </Card>

          {/* Authoritative Backend Capacity Breakdown */}
          <Card className="p-5 sm:p-6 space-y-4">
            <h2 className="text-[17px] font-semibold">Effective capacity (backend)</h2>
            {summaryQuery.isLoading ? (
              <Skeleton className="h-32 w-full" />
            ) : !summary ? (
              <p className="text-[13px] text-[var(--ism-text-secondary)]">Save a policy to inspect backend capacity.</p>
            ) : (
              <>
                <div className="grid grid-cols-2 gap-3">
                  <div className="rounded-xl border border-[var(--ism-primary)]/25 bg-[var(--ism-primary-soft)]/45 p-3.5">
                    <p className="text-[12px] text-[var(--ism-text-secondary)]">Effective weekly cap</p>
                    <p data-testid="effective-weekly-cap" className="mt-1 text-[28px] font-semibold tabular-nums text-[var(--ism-primary-text)]">
                      {summary.effectiveWeeklyUpperBound}
                    </p>
                  </div>
                  <div className="rounded-xl border border-[var(--ism-border)] p-3.5">
                    <p className="text-[12px] text-[var(--ism-text-secondary)]">Eligible teaching slots</p>
                    <p className="mt-1 text-[28px] font-semibold tabular-nums">{summary.eligibleTeachingPeriods}</p>
                  </div>
                  <div className="rounded-lg border border-[var(--ism-border)] p-3">
                    <p className="text-[11.5px] text-[var(--ism-text-muted)]">Calendar teaching slots</p>
                    <p className="text-[18px] font-semibold tabular-nums">{summary.totalCalendarTeachingPeriods}</p>
                  </div>
                  <div className="rounded-lg border border-[var(--ism-border)] p-3">
                    <p className="text-[11.5px] text-[var(--ism-text-muted)]">Admin-blocked slots</p>
                    <p className="text-[18px] font-semibold tabular-nums">{summary.adminBlockedPeriods}</p>
                  </div>
                </div>

                {summary.dailyBreakdowns.length > 0 && (
                  <div className="overflow-x-auto">
                    <table className="w-full text-[12.5px]">
                      <thead className="border-b border-[var(--ism-border)] text-[var(--ism-text-muted)]">
                        <tr>
                          <th className="py-2 text-left font-medium">Day</th>
                          <th className="py-2 text-right font-medium">Slots</th>
                          <th className="py-2 text-right font-medium">Eligible</th>
                          <th className="py-2 text-right font-medium">Eff. cap</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-[var(--ism-border)] tabular-nums">
                        {summary.dailyBreakdowns.map((d) => (
                          <tr key={d.dayOfWeek}>
                            <td className="py-1.5 font-medium">{DAY_NAMES[d.dayOfWeek]?.short ?? d.dayOfWeek}</td>
                            <td className="py-1.5 text-right">{d.teachingPeriods}</td>
                            <td className="py-1.5 text-right">{d.eligibleTeachingPeriods}</td>
                            <td className="py-1.5 text-right font-semibold">{d.effectiveDailyUpperBound}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}

                {summary.diagnostics.length > 0 && (
                  <div className="space-y-2">
                    <p className="text-[12px] font-semibold uppercase tracking-[0.04em] text-[var(--ism-text-muted)]">
                      Backend diagnostics
                    </p>
                    {summary.diagnostics.map((d, i) => (
                      <div
                        key={`${d.code}-${i}`}
                        className={cn(
                          "rounded-lg border p-2.5 text-[12.5px]",
                          d.severity === "ERROR"
                            ? "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)]"
                            : "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)]"
                        )}
                      >
                        <strong className="mr-1.5">{d.code}:</strong>
                        {d.message}
                      </div>
                    ))}
                  </div>
                )}
              </>
            )}
          </Card>
        </div>
      )}

      {/* ===== TAB 3: AVAILABILITY ===== */}
      {tab === "availability" && (
        <Card className="p-5 sm:p-6 space-y-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-[17px] font-semibold">Weekly availability &amp; preferences</h2>
              <p className="text-[13px] text-[var(--ism-text-secondary)]">
                Sparse model: only exceptions are stored; unselected periods remain Available.
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              {availEtag && <Badge tone="neutral">{availEtag.replace(/"/g, "")}</Badge>}
              {!isArchived && (
                <Button
                  variant="primary"
                  size="sm"
                  disabled={!availDirty}
                  loading={saveAvailMut.isPending}
                  onClick={() => saveAvailMut.mutate()}
                >
                  <Save className="h-3.5 w-3.5" /> Save availability
                </Button>
              )}
            </div>
          </div>

          {availError && (
            <ErrorPanel
              title={availError.isStaleVersion ? "Availability or calendar changed in another tab" : "Could not save availability"}
              message={
                availError.isStaleVersion
                  ? `${availError.message} Your unsaved selections are preserved below.`
                  : availError.message
              }
              correlationId={availError.correlationId}
              onRetry={() => {
                setAvailDirty(false);
                setAvailError(null);
                void availQuery.refetch();
              }}
            />
          )}

          {availQuery.isLoading ? (
            <Skeleton className="h-48 w-full" />
          ) : workingGridDays.length === 0 ? (
            <EmptyState
              icon={<CalendarClock className="h-5 w-5" />}
              title="No calendar slots configured"
              description="Configure working days and periods in the Academic calendar before setting teacher availability."
              action={<Link to="/app/calendar"><Button variant="primary" size="sm">Open calendar</Button></Link>}
            />
          ) : (
            <>
              {/* Legend & Multi-Select Toolbar */}
              <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 p-3">
                <div className="flex flex-wrap items-center gap-2 text-[12px]">
                  <span className="inline-flex items-center gap-1 rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 py-0.5">Available</span>
                  <span className="inline-flex items-center gap-1 rounded-md border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] px-2 py-0.5 text-[var(--ism-danger)]">Unavailable</span>
                  <span className="inline-flex items-center gap-1 rounded-md border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] px-2 py-0.5 text-[var(--ism-warning)]">Admin free</span>
                  <span className="inline-flex items-center gap-1 rounded-md border border-[var(--ism-success-border)] bg-[var(--ism-success-bg)] px-2 py-0.5 text-[var(--ism-success)]">Preferred</span>
                </div>
                {!isArchived && (
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-[12.5px] font-medium tabular-nums text-[var(--ism-text-secondary)]">
                      {selectedSlots.length} selected
                    </span>
                    <Input
                      aria-label="Reason for selected slots"
                      placeholder="Reason (optional)"
                      value={bulkReason}
                      onChange={(e) => setBulkReason(e.target.value)}
                      className="h-8 w-36 text-[12.5px]"
                    />
                    <Button variant="outline" size="sm" disabled={selectedSlots.length === 0} onClick={() => applyStateToSelected("AVAILABLE")}>
                      Clear
                    </Button>
                    <Button variant="outline" size="sm" disabled={selectedSlots.length === 0} onClick={() => applyStateToSelected("UNAVAILABLE")}>
                      Unavailable
                    </Button>
                    <Button variant="outline" size="sm" disabled={selectedSlots.length === 0} onClick={() => applyStateToSelected("PREFERRED")}>
                      Preferred
                    </Button>
                    <Button variant="outline" size="sm" disabled={selectedSlots.length === 0} onClick={() => applyStateToSelected("ADMIN_FREE_REQUIRED")}>
                      Admin free
                    </Button>
                  </div>
                )}
              </div>

              {/* Mobile Day Tabs */}
              <div className="flex gap-1 overflow-x-auto md:hidden">
                {workingGridDays.map((d) => (
                  <button
                    key={d.dayOfWeek}
                    type="button"
                    onClick={() => setMobileDow(d.dayOfWeek)}
                    className={cn(
                      "rounded-lg border px-3 py-1.5 text-[13px] font-medium shrink-0 cursor-pointer",
                      mobileDow === d.dayOfWeek
                        ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                        : "border-[var(--ism-border)] text-[var(--ism-text-secondary)]"
                    )}
                  >
                    {DAY_NAMES[d.dayOfWeek].short}
                  </button>
                ))}
              </div>

              {/* Grid: stacked day columns on desktop, single day on mobile */}
              <div className="grid gap-3 md:grid-cols-2 lg:grid-cols-3 xl:grid-cols-6">
                {workingGridDays.map((day) => {
                  const whole = dayPrefs[day.dayOfWeek]?.type ?? "AVAILABLE";
                  const teachingSlots = day.slots.filter((s) => s.slotType === "TEACHING");
                  const hiddenOnMobile = day.dayOfWeek !== mobileDow;
                  return (
                    <div
                      key={day.dayOfWeek}
                      className={cn(
                        "rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/40 p-3 space-y-2.5",
                        hiddenOnMobile && "hidden md:block"
                      )}
                    >
                      <div className="space-y-2 border-b border-[var(--ism-border)] pb-2.5">
                        <div className="flex items-center justify-between">
                          <h3 className="text-[13.5px] font-semibold">{DAY_NAMES[day.dayOfWeek].full}</h3>
                          <span className="text-[11px] tabular-nums text-[var(--ism-text-muted)]">
                            {teachingSlots.length}P
                          </span>
                        </div>
                        <select
                          aria-label={`${DAY_NAMES[day.dayOfWeek].full} whole-day restriction`}
                          disabled={isArchived}
                          value={whole}
                          onChange={(e) => setWholeDay(day.dayOfWeek, e.target.value as AvailabilityState)}
                          className="h-8 w-full rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
                        >
                          <option value="AVAILABLE">Normal day</option>
                          <option value="UNAVAILABLE">Whole day unavailable</option>
                          <option value="ADMIN_FREE_REQUIRED">Whole day admin free</option>
                        </select>
                      </div>

                      <div className="space-y-1.5">
                        {teachingSlots.map((slot) => {
                          const eff = effectiveSlotState(day.dayOfWeek, slot.timeSlotId);
                          const isSelected = selectedSlots.includes(slot.timeSlotId);
                          const blockedByDay = whole === "UNAVAILABLE" || whole === "ADMIN_FREE_REQUIRED";
                          return (
                            <button
                              key={slot.timeSlotId}
                              type="button"
                              disabled={isArchived || blockedByDay}
                              aria-pressed={isSelected}
                              onClick={() => toggleSlotSelection(slot.timeSlotId)}
                              className={cn(
                                "flex w-full items-center justify-between gap-1.5 rounded-lg border px-2.5 py-2 text-left text-[12px] transition-all cursor-pointer disabled:cursor-default disabled:opacity-75",
                                stateBadgeClass(eff, isSelected)
                              )}
                            >
                              <span className="min-w-0">
                                <span className="block font-semibold truncate">{slot.label}</span>
                                <span className="block text-[10.5px] tabular-nums">
                                  {slot.startTime.slice(0, 5)}
                                </span>
                              </span>
                              <span className="text-[10.5px] font-medium shrink-0">
                                {shortStateLabel(eff)}
                              </span>
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  );
                })}
              </div>

              {!isArchived && availDirty && (
                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--ism-border)] pt-4">
                  <span className="inline-flex items-center gap-1.5 text-[12.5px] text-[var(--ism-text-secondary)]">
                    <CheckCircle2 className="h-4 w-4 text-[var(--ism-primary-text)]" />
                    Unsaved sparse changes: {Object.keys(dayPrefs).length} whole-day, {Object.keys(slotPrefs).length} slot rule(s).
                  </span>
                  <div className="flex items-center gap-2">
                    <Button variant="outline" size="sm" onClick={() => { setAvailDirty(false); setSelectedSlots([]); setAvailError(null); }}>
                      <Undo2 className="h-3.5 w-3.5" /> Discard
                    </Button>
                    <Button variant="primary" size="sm" loading={saveAvailMut.isPending} onClick={() => saveAvailMut.mutate()}>
                      <Save className="h-3.5 w-3.5" /> Save availability
                    </Button>
                  </div>
                </div>
              )}
            </>
          )}
        </Card>
      )}
    </div>
  );
}
