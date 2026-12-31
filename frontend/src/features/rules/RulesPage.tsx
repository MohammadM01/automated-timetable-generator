import { useEffect, useMemo, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  CheckCircle2,
  Lock,
  Plus,
  RotateCcw,
  Save,
  SlidersHorizontal,
  Trash2,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import {
  DAY_SHORT,
  HARD_CONSTRAINT_LABELS,
  SOFT_WEIGHT_META,
} from "../../lib/schoolConfig/helpers";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { dashboardApi } from "../dashboard/dashboardApi";
import { calendarApi } from "../calendar/calendarApi";
import { classesApi } from "../classes/classesApi";
import { subjectsApi } from "../subjects/subjectsApi";
import { rulesApi } from "./rulesApi";
import type {
  RuleProfileResponse,
  SoftWeightsDto,
  SubjectSlotPreferenceType,
} from "../../types/schoolConfigApi";

const PREF_CYCLE: Array<SubjectSlotPreferenceType | null> = [null, "PREFERRED", "AVOIDED", "PROHIBITED"];

export default function RulesPage() {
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

  const [tab, setTab] = useState<"weights" | "subject-prefs">("weights");
  const [actionError, setActionError] = useState<ApiClientError | null>(null);

  // Rule Profile state
  const [activeProfile, setActiveProfile] = useState<RuleProfileResponse | null>(null);
  const [profileEtag, setProfileEtag] = useState<string | null>(null);
  const [profileName, setProfileName] = useState("");
  const [weights, setWeights] = useState<SoftWeightsDto>({
    balancedDailyLoad: 100,
    minimizeTeacherGaps: 100,
    subjectDistribution: 100,
    preferredMorningSubjects: 100,
    avoidLateSubjects: 100,
    preferredTeacherPeriods: 100,
    balancedFreeSpread: 100,
    avoidAdjacentSingles: 100,
  });
  const [newProfileOpen, setNewProfileOpen] = useState(false);
  const [newProfileName, setNewProfileName] = useState("");

  // Subject Slot Prefs state
  const [prefScope, setPrefScope] = useState<"standard" | "class">("standard");
  const [prefStdId, setPrefStdId] = useState("");
  const [prefClassId, setPrefClassId] = useState("");
  const [prefSubjId, setPrefSubjId] = useState("");
  const [prefDraft, setPrefDraft] = useState<Map<string, SubjectSlotPreferenceType>>(new Map());

  const profilesQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "rule-profiles"],
    queryFn: ({ signal }) => rulesApi.listProfiles(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const effectiveQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "rule-profile-effective"],
    queryFn: ({ signal }) => rulesApi.getEffectiveProfile(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  useEffect(() => {
    if (!effectiveQuery.data) return;
    setActiveProfile(effectiveQuery.data.data);
    setProfileEtag(effectiveQuery.data.etag);
    setProfileName(effectiveQuery.data.data.name);
    setWeights(effectiveQuery.data.data.weights);
  }, [effectiveQuery.data]);

  const calendarQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "calendar"],
    queryFn: ({ signal }) => calendarApi.getCalendar(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId && tab === "subject-prefs"),
  });

  const standardsQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "standards"],
    queryFn: ({ signal }) => classesApi.listStandards(selectedYearId!, true, signal),
    enabled: Boolean(schoolId && selectedYearId && tab === "subject-prefs"),
  });

  const classesQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-sections"],
    queryFn: ({ signal }) => classesApi.listClassSections(selectedYearId!, { active: true }, signal),
    enabled: Boolean(schoolId && selectedYearId && tab === "subject-prefs"),
  });

  const subjectsQuery = useQuery({
    queryKey: ["school", schoolId, "subjects-all"],
    queryFn: ({ signal }) => subjectsApi.listSubjects({ active: true, size: 200 }, signal),
    enabled: Boolean(schoolId && tab === "subject-prefs"),
  });

  const standards = useMemo(() => standardsQuery.data?.items ?? [], [standardsQuery.data]);
  const classes = useMemo(() => classesQuery.data?.items ?? [], [classesQuery.data]);
  const subjects = useMemo(() => subjectsQuery.data?.items ?? [], [subjectsQuery.data]);

  useEffect(() => {
    if (!prefStdId && standards.length > 0) setPrefStdId(standards[0].id);
    if (!prefClassId && classes.length > 0) setPrefClassId(classes[0].id);
    if (!prefSubjId && subjects.length > 0) setPrefSubjId(subjects[0].id);
  }, [standards, classes, subjects, prefStdId, prefClassId, prefSubjId]);

  const slotPrefsQuery = useQuery({
    queryKey: [
      "school",
      schoolId,
      "year",
      selectedYearId,
      "slot-prefs",
      prefScope,
      prefScope === "standard" ? prefStdId : prefClassId,
      prefSubjId,
    ],
    queryFn: ({ signal }) =>
      prefScope === "standard"
        ? rulesApi.getStandardPrefs(selectedYearId!, prefStdId, prefSubjId, signal)
        : rulesApi.getClassPrefs(selectedYearId!, prefClassId, prefSubjId, signal),
    enabled: Boolean(
      schoolId &&
        selectedYearId &&
        tab === "subject-prefs" &&
        prefSubjId &&
        (prefScope === "standard" ? prefStdId : prefClassId)
    ),
  });

  const slotPrefMatches =
    Boolean(slotPrefsQuery.data) &&
    slotPrefsQuery.data?.data.subjectId === prefSubjId &&
    (prefScope === "standard"
      ? slotPrefsQuery.data?.data.standardId === prefStdId && slotPrefsQuery.data?.data.classSectionId === null
      : slotPrefsQuery.data?.data.classSectionId === prefClassId);
  const currentPrefEtag = slotPrefMatches ? slotPrefsQuery.data?.etag ?? null : null;

  useEffect(() => {
    if (!slotPrefMatches || !slotPrefsQuery.data) return;
    const next = new Map<string, SubjectSlotPreferenceType>();
    for (const p of slotPrefsQuery.data.data.directPreferences) {
      next.set(p.timeSlotId, p.preferenceType);
    }
    setPrefDraft(next);
  }, [slotPrefMatches, slotPrefsQuery.data]);

  function invalidateProfiles() {
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "rule-profiles"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "rule-profile-effective"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status", selectedYearId] });
  }

  const saveWeightsMut = useMutation({
    mutationFn: async () => {
      if (!selectedYearId || !activeProfile) throw new Error("No profile loaded.");
      if (!activeProfile.persisted) {
        return rulesApi.createProfile(selectedYearId, {
          name: profileName.trim() || "Default School Profile",
          weights,
          activateAsDefault: true,
        });
      }
      return rulesApi.updateProfile(
        selectedYearId,
        activeProfile.id,
        { name: profileName.trim(), weights },
        profileEtag
      );
    },
    onSuccess: (res) => {
      setActionError(null);
      setActiveProfile(res.data);
      setProfileEtag(res.etag);
      invalidateProfiles();
      toast.notify({ title: "Scheduling weights saved", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const createProfileMut = useMutation({
    mutationFn: () =>
      rulesApi.createProfile(selectedYearId!, {
        name: newProfileName.trim(),
        weights,
        activateAsDefault: true,
      }),
    onSuccess: (res) => {
      setActionError(null);
      setNewProfileOpen(false);
      setNewProfileName("");
      setActiveProfile(res.data);
      setProfileEtag(res.etag);
      invalidateProfiles();
      toast.notify({ title: `Created and activated "${res.data.name}"`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const resetMut = useMutation({
    mutationFn: () => rulesApi.resetDefaults(selectedYearId!, activeProfile!.id, profileEtag),
    onSuccess: (res) => {
      setActionError(null);
      setActiveProfile(res.data);
      setProfileEtag(res.etag);
      setWeights(res.data.weights);
      invalidateProfiles();
      toast.notify({ title: "Weights reset to recommended defaults", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const activateMut = useMutation({
    mutationFn: (p: RuleProfileResponse) => rulesApi.activateProfile(selectedYearId!, p.id, `"rp-${p.id}-v${p.versionLock}"`),
    onSuccess: (res) => {
      setActionError(null);
      setActiveProfile(res.data);
      setProfileEtag(res.etag);
      invalidateProfiles();
      toast.notify({ title: `Activated "${res.data.name}"`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const savePrefsMut = useMutation({
    mutationFn: () => {
      const preferences = Array.from(prefDraft.entries()).map(([timeSlotId, preferenceType]) => ({
        timeSlotId,
        preferenceType,
      }));
      if (prefScope === "standard") {
        return rulesApi.replaceStandardPrefs(selectedYearId!, prefStdId, prefSubjId, { preferences }, currentPrefEtag);
      }
      return rulesApi.replaceClassPrefs(selectedYearId!, prefClassId, prefSubjId, { preferences }, currentPrefEtag);
    },
    onSuccess: (res) => {
      setActionError(null);
      const savedScope = res.data.classSectionId ? "class" : "standard";
      const savedTargetId = res.data.classSectionId ?? res.data.standardId;
      queryClient.setQueryData(
        ["school", schoolId, "year", selectedYearId, "slot-prefs", savedScope, savedTargetId, res.data.subjectId],
        res
      );
      toast.notify({ title: "Subject slot preferences saved", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const clearPrefsMut = useMutation({
    mutationFn: () =>
      prefScope === "standard"
        ? rulesApi.clearStandardPrefs(selectedYearId!, prefStdId, prefSubjId, currentPrefEtag)
        : rulesApi.clearClassPrefs(selectedYearId!, prefClassId, prefSubjId, currentPrefEtag),
    onSuccess: () => {
      setActionError(null);
      setPrefDraft(new Map());
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "slot-prefs"] });
      toast.notify({ title: "Cleared direct slot preferences", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  function cycleSlotPref(slotId: string) {
    const current = prefDraft.get(slotId) ?? null;
    const next = PREF_CYCLE[(PREF_CYCLE.indexOf(current) + 1) % PREF_CYCLE.length];
    const map = new Map(prefDraft);
    if (next === null) map.delete(slotId);
    else map.set(slotId, next);
    setPrefDraft(map);
  }

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<SlidersHorizontal className="h-5 w-5" />}
        title="Create an academic year first"
        description="Scheduling rule profiles and subject slot preferences are scoped per academic year."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[26px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Rules &amp; preferences
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Tune schedule quality preferences (0–1000) and preferred subject periods. Manage teacher limits and availability from <Link to="/app/teachers" className="text-[var(--ism-primary-text)] hover:underline">Teachers</Link>.
          </p>
        </div>
        <div className="flex gap-1 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] p-1">
          <button
            type="button"
            onClick={() => setTab("weights")}
            className={cn(
              "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer",
              tab === "weights" ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "text-[var(--ism-text-secondary)]"
            )}
          >
            Rule profiles &amp; weights
          </button>
          <button
            type="button"
            onClick={() => setTab("subject-prefs")}
            className={cn(
              "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer",
              tab === "subject-prefs" ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "text-[var(--ism-text-secondary)]"
            )}
          >
            Subject slot preferences
          </button>
        </div>
      </div>

      {actionError && (
        <ErrorPanel
          title={actionError.isStaleVersion ? "Version conflict (412)" : "Could not save rule changes"}
          message={actionError.message}
          correlationId={actionError.correlationId}
          onRetry={() => {
            setActionError(null);
            invalidateProfiles();
          }}
        />
      )}

      {tab === "weights" ? (
        <div className="grid gap-5 lg:grid-cols-[1.3fr_0.7fr]">
          <Card className="p-5 sm:p-6 space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-[16px] font-semibold text-[var(--ism-text)]">
                  Soft optimization weights
                </h2>
                <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
                  Soft rules guide schedule quality (higher weight = stronger preference). Set to 0 to ignore a preference.
                </p>
              </div>
              <div className="flex flex-wrap gap-2">
                <Button variant="outline" size="sm" onClick={() => setNewProfileOpen(true)}>
                  <Plus className="h-3.5 w-3.5" /> New profile
                </Button>
                {activeProfile?.persisted && (
                  <Button variant="outline" size="sm" disabled={resetMut.isPending} onClick={() => resetMut.mutate()}>
                    <RotateCcw className="h-3.5 w-3.5" /> Reset defaults
                  </Button>
                )}
              </div>
            </div>

            {effectiveQuery.isLoading ? (
              <Skeleton className="h-64 w-full" />
            ) : (
              <>
                <div className="grid gap-3 sm:grid-cols-2">
                  <Field label="Profile name" htmlFor="profile-name">
                    <Input
                      id="profile-name"
                      value={profileName}
                      onChange={(e) => setProfileName(e.target.value)}
                      maxLength={80}
                    />
                  </Field>
                  {profilesQuery.data && profilesQuery.data.items.length > 0 && (
                    <div className="space-y-1.5">
                      <span className="block text-[13px] font-medium text-[var(--ism-text)]">Saved profiles</span>
                      <div className="flex flex-wrap gap-1.5">
                        {profilesQuery.data.items.map((p) => (
                          <button
                            key={p.id}
                            type="button"
                            onClick={() => {
                              if (!p.isDefault) activateMut.mutate(p);
                            }}
                            className={cn(
                              "inline-flex items-center gap-1 rounded-full border px-2.5 py-1 text-[12px] font-medium cursor-pointer",
                              p.isDefault
                                ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                                : "border-[var(--ism-border)] text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)]"
                            )}
                          >
                            {p.isDefault && <CheckCircle2 className="h-3 w-3" />}
                            {p.name}
                          </button>
                        ))}
                      </div>
                    </div>
                  )}
                </div>

                <div className="divide-y divide-[var(--ism-border)]">
                  {SOFT_WEIGHT_META.map((meta) => (
                    <div key={meta.key} className="grid gap-2 py-3 sm:grid-cols-[1fr_170px] sm:items-center">
                      <div>
                        <p className="text-[13.5px] font-medium text-[var(--ism-text)]">{meta.label}</p>
                        <p className="text-[12px] text-[var(--ism-text-secondary)]">{meta.description}</p>
                      </div>
                      <div className="flex items-center gap-2">
                        <input
                          type="range"
                          aria-label={meta.label}
                          min={0}
                          max={1000}
                          step={5}
                          value={weights[meta.key]}
                          onChange={(e) =>
                            setWeights((prev) => ({ ...prev, [meta.key]: Number(e.target.value) }))
                          }
                          className="w-full accent-[var(--ism-primary)]"
                        />
                        <Input
                          type="number"
                          aria-label={`${meta.label} weight value`}
                          min={0}
                          max={1000}
                          value={weights[meta.key]}
                          onChange={(e) =>
                            setWeights((prev) => ({
                              ...prev,
                              [meta.key]: Math.max(0, Math.min(1000, Number(e.target.value) || 0)),
                            }))
                          }
                          className="h-8 w-18 px-2 text-right text-[12.5px] tabular-nums"
                        />
                      </div>
                    </div>
                  ))}
                </div>

                <div className="flex justify-end">
                  <Button disabled={saveWeightsMut.isPending} onClick={() => saveWeightsMut.mutate()}>
                    <Save className="h-4 w-4" /> {saveWeightsMut.isPending ? "Saving…" : "Save profile weights"}
                  </Button>
                </div>
              </>
            )}
          </Card>

          <Card className="p-5 h-fit space-y-3">
            <div className="flex items-center gap-2">
              <Lock className="h-4 w-4 text-[var(--ism-primary-text)]" />
              <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">Always-enforced hard rules</h2>
            </div>
            <p className="text-[12.5px] text-[var(--ism-text-secondary)] leading-relaxed">
              Hard rules can never be disabled or traded off against soft scores. Every generated timetable must pass an independent validator against these rules before publication.
            </p>
            <ul className="space-y-2 pt-1 text-[12.5px] text-[var(--ism-text)]">
              {(activeProfile?.immutableHardConstraints ?? Object.keys(HARD_CONSTRAINT_LABELS)).map((code) => (
                <li key={code} className="flex items-start gap-2">
                  <Badge tone="brand" className="shrink-0 font-mono text-[10.5px]">{code}</Badge>
                  <span className="text-[var(--ism-text-secondary)] leading-snug">
                    {HARD_CONSTRAINT_LABELS[code] ?? "Mandatory scheduling invariant."}
                  </span>
                </li>
              ))}
            </ul>
          </Card>
        </div>
      ) : (
        <Card className="p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <div className="flex rounded-lg border border-[var(--ism-border)] p-0.5">
                <button
                  type="button"
                  onClick={() => setPrefScope("standard")}
                  className={cn(
                    "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer",
                    prefScope === "standard" ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "text-[var(--ism-text-secondary)]"
                  )}
                >
                  Standard
                </button>
                <button
                  type="button"
                  onClick={() => setPrefScope("class")}
                  className={cn(
                    "rounded-md px-3 py-1.5 text-[13px] font-medium cursor-pointer",
                    prefScope === "class" ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]" : "text-[var(--ism-text-secondary)]"
                  )}
                >
                  Class override
                </button>
              </div>
              {prefScope === "standard" ? (
                <select
                  aria-label="Standard for subject preferences"
                  value={prefStdId}
                  onChange={(e) => setPrefStdId(e.target.value)}
                  className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
                >
                  {standards.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                </select>
              ) : (
                <select
                  aria-label="Class for subject preferences"
                  value={prefClassId}
                  onChange={(e) => setPrefClassId(e.target.value)}
                  className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
                >
                  {classes.map((c) => <option key={c.id} value={c.id}>{c.displayName}</option>)}
                </select>
              )}
              <select
                aria-label="Subject for slot preferences"
                value={prefSubjId}
                onChange={(e) => setPrefSubjId(e.target.value)}
                className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
              >
                {subjects.map((s) => <option key={s.id} value={s.id}>{s.name} ({s.code})</option>)}
              </select>
            </div>
            <div className="flex gap-2">
              <Button variant="outline" size="sm" disabled={clearPrefsMut.isPending} onClick={() => clearPrefsMut.mutate()}>
                <Trash2 className="h-3.5 w-3.5" /> Clear direct
              </Button>
              <Button size="sm" disabled={!slotPrefMatches || slotPrefsQuery.isFetching || !currentPrefEtag || savePrefsMut.isPending} onClick={() => savePrefsMut.mutate()}>
                <Save className="h-3.5 w-3.5" /> Save preferences
              </Button>
            </div>
          </div>

          <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
            Click any teaching slot to cycle: <strong>Neutral</strong> →{" "}
            <span className="text-[var(--ism-success)] font-medium">PREFERRED</span> (soft) →{" "}
            <span className="text-[var(--ism-warning)] font-medium">AVOIDED</span> (soft) →{" "}
            <span className="text-[var(--ism-danger)] font-medium">PROHIBITED</span> (hard block).
          </p>

          {calendarQuery.isLoading || slotPrefsQuery.isLoading ? (
            <Skeleton className="h-52 w-full" />
          ) : (
            <div className="space-y-2.5">
              {(calendarQuery.data?.data.days ?? [])
                .filter((d) => d.isWorkingDay)
                .map((day) => (
                  <div key={day.dayOfWeek} className="rounded-lg border border-[var(--ism-border)] p-3">
                    <p className="mb-2 text-[13px] font-semibold text-[var(--ism-text)]">
                      {DAY_SHORT[day.dayOfWeek] ?? `Day ${day.dayOfWeek}`}
                    </p>
                    <div className="flex flex-wrap gap-1.5">
                      {day.slots.map((slot) => {
                        if (slot.slotType !== "TEACHING" || !slot.id) {
                          return (
                            <span
                              key={`${day.dayOfWeek}-${slot.sequenceNo}`}
                              className="rounded border border-dashed border-[var(--ism-border)] px-2 py-1 text-[11px] text-[var(--ism-text-muted)]"
                            >
                              {slot.label}
                            </span>
                          );
                        }
                        const pref = prefDraft.get(slot.id) ?? null;
                        return (
                          <button
                            key={slot.id}
                            type="button"
                            onClick={() => cycleSlotPref(slot.id!)}
                            className={cn(
                              "rounded-md border px-2.5 py-1 text-[12px] font-medium cursor-pointer transition-colors",
                              pref === "PREFERRED" && "border-[var(--ism-success-border)] bg-[var(--ism-success-bg)] text-[var(--ism-success)]",
                              pref === "AVOIDED" && "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] text-[var(--ism-warning)]",
                              pref === "PROHIBITED" && "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] text-[var(--ism-danger)]",
                              !pref && "border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text)] hover:bg-[var(--ism-surface-muted)]"
                            )}
                            title={pref ? `${slot.label}: ${pref}` : `${slot.label}: Neutral`}
                          >
                            {slot.label}{pref ? ` · ${pref.slice(0, 4)}` : ""}
                          </button>
                        );
                      })}
                    </div>
                  </div>
                ))}
            </div>
          )}
        </Card>
      )}

      <Dialog
        open={newProfileOpen}
        onClose={() => setNewProfileOpen(false)}
        title="Create rule profile"
        description="Copies the current soft weights into a new named profile and activates it."
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            createProfileMut.mutate();
          }}
        >
          <Field label="Profile name" htmlFor="new-profile-name" required>
            <Input
              id="new-profile-name"
              value={newProfileName}
              onChange={(e) => setNewProfileName(e.target.value)}
              required
              minLength={2}
              maxLength={80}
              placeholder="Exam-term balanced weights"
            />
          </Field>
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => setNewProfileOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={createProfileMut.isPending}>
              {createProfileMut.isPending ? "Creating…" : "Create & activate"}
            </Button>
          </div>
        </form>
      </Dialog>
    </div>
  );
}
