import { useEffect, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertCircle,
  Archive,
  Calendar,
  CalendarPlus,
  CheckCircle2,
  Database,
  Lock,
  Pencil,
  Plus,
  RefreshCw,
  Save,
  School,
  SlidersHorizontal,
  Trash2,
  Undo2,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { useAuth } from "../auth/AuthProvider";
import { dataManagementApi } from "../data-management/dataManagementApi";
import type { AppShellContext } from "../../app/layouts/AppShell";
import type { AcademicTermResponse, AcademicYearResponse, UnusedSlotPolicy } from "../../types/api";
import { schoolApi } from "./schoolApi";

const TIMEZONES = [
  "Asia/Kolkata", "Asia/Dubai", "Europe/London", "Europe/Berlin",
  "America/New_York", "America/Chicago", "America/Los_Angeles",
  "Asia/Singapore", "Australia/Sydney", "UTC",
];

type SettingsTab = "profile" | "years" | "preferences" | "data";

function ConflictDialog({
  open,
  onReviewLatest,
  onKeepChanges,
  onCancel,
}: {
  open: boolean;
  onReviewLatest: () => void;
  onKeepChanges: () => void;
  onCancel: () => void;
}) {
  return (
    <Dialog
      open={open}
      onClose={onCancel}
      title="This information has changed"
      description="Someone updated this information while you were editing it. Review the latest version before saving."
    >
      <p className="text-[13.5px] leading-relaxed text-[var(--ism-text-secondary)]">
        Your unsaved edits are still preserved on screen so you will not lose any typing.
      </p>
      <div className="mt-5 flex flex-wrap justify-end gap-2">
        <Button variant="ghost" size="sm" onClick={onCancel}>Cancel</Button>
        <Button variant="outline" size="sm" onClick={onKeepChanges}>Keep my changes</Button>
        <Button variant="primary" size="sm" onClick={onReviewLatest}>Review latest version</Button>
      </div>
    </Dialog>
  );
}

export default function SchoolSettingsPage() {
  const { user, refreshSession } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const { notify } = useToast();

  const [activeTab, setActiveTab] = useState<SettingsTab>("profile");

  // ---- School Profile ----
  const profileQuery = useQuery({
    queryKey: ["school", schoolId, "profile"],
    queryFn: ({ signal }) => schoolApi.getProfile(signal),
    enabled: Boolean(schoolId),
  });
  const [name, setName] = useState("");
  const [address, setAddress] = useState("");
  const [contactEmail, setContactEmail] = useState("");
  const [contactPhone, setContactPhone] = useState("");
  const [timezone, setTimezone] = useState("Asia/Kolkata");
  const [profileEtag, setProfileEtag] = useState<string | null>(null);
  const [profileDirty, setProfileDirty] = useState(false);
  const [profileError, setProfileError] = useState<ApiClientError | null>(null);
  const [profileConflictOpen, setProfileConflictOpen] = useState(false);

  useEffect(() => {
    if (profileQuery.data && !profileDirty) {
      const p = profileQuery.data.data;
      setName(p.name);
      setAddress(p.address ?? "");
      setContactEmail(p.contactEmail ?? "");
      setContactPhone(p.contactPhone ?? "");
      setTimezone(p.timezone);
      setProfileEtag(profileQuery.data.etag);
    }
  }, [profileQuery.data, profileDirty]);

  const saveProfile = useMutation({
    mutationFn: () =>
      schoolApi.updateProfile(
        {
          name: name.trim(),
          address: address.trim() || undefined,
          contactEmail: contactEmail.trim() || undefined,
          contactPhone: contactPhone.trim() || undefined,
          timezone,
        },
        profileEtag
      ),
    onSuccess: async (res) => {
      setProfileEtag(res.etag);
      setProfileDirty(false);
      setProfileError(null);
      setProfileConflictOpen(false);
      queryClient.setQueryData(["school", schoolId, "profile"], res);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      await refreshSession();
      notify({ tone: "success", title: "School details saved successfully." });
    },
    onError: (err) => {
      const apiErr = err instanceof ApiClientError ? err : null;
      if (apiErr?.isStaleVersion) {
        setProfileError(null);
        setProfileConflictOpen(true);
      } else {
        setProfileError(apiErr);
      }
    },
  });

  // ---- Scheduling Preferences ----
  const settingsQuery = useQuery({
    queryKey: ["school", schoolId, "settings"],
    queryFn: ({ signal }) => schoolApi.getSettings(signal),
    enabled: Boolean(schoolId),
  });
  const [unusedPolicy, setUnusedPolicy] = useState<UnusedSlotPolicy>("ALLOW_FREE_PERIODS");
  const [breakResets, setBreakResets] = useState(true);
  const [defaultMaxConsec, setDefaultMaxConsec] = useState("3");
  const [settingsEtag, setSettingsEtag] = useState<string | null>(null);
  const [settingsDirty, setSettingsDirty] = useState(false);
  const [settingsError, setSettingsError] = useState<ApiClientError | null>(null);
  const [settingsConflictOpen, setSettingsConflictOpen] = useState(false);

  useEffect(() => {
    if (settingsQuery.data && !settingsDirty) {
      const s = settingsQuery.data.data;
      setUnusedPolicy(s.unusedSlotPolicy);
      setBreakResets(s.breakResetsConsecutive);
      setDefaultMaxConsec(String(s.defaultMaxConsecutivePeriods));
      setSettingsEtag(settingsQuery.data.etag);
    }
  }, [settingsQuery.data, settingsDirty]);

  const saveSettings = useMutation({
    mutationFn: () =>
      schoolApi.updateSettings(
        {
          unusedSlotPolicy: unusedPolicy,
          breakResetsConsecutive: breakResets,
          defaultMaxConsecutivePeriods: Number(defaultMaxConsec),
        },
        settingsEtag
      ),
    onSuccess: (res) => {
      setSettingsEtag(res.etag);
      setSettingsDirty(false);
      setSettingsError(null);
      setSettingsConflictOpen(false);
      queryClient.setQueryData(["school", schoolId, "settings"], res);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      notify({ tone: "success", title: "Scheduling preferences saved successfully." });
    },
    onError: (err) => {
      const apiErr = err instanceof ApiClientError ? err : null;
      if (apiErr?.isStaleVersion) {
        setSettingsError(null);
        setSettingsConflictOpen(true);
      } else {
        setSettingsError(apiErr);
      }
    },
  });

  // ---- Academic Years & Terms ----
  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => schoolApi.listYears(signal),
    enabled: Boolean(schoolId),
  });
  useEffect(() => {
    if (yearsQuery.data) {
      setYears(yearsQuery.data);
      if (!selectedYearId && yearsQuery.data.length > 0) {
        const active = yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0];
        setSelectedYearId(active.id);
      }
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const [newYearOpen, setNewYearOpen] = useState(false);
  const [yrLabel, setYrLabel] = useState("2027-2028");
  const [yrStart, setYrStart] = useState("2027-06-01");
  const [yrEnd, setYrEnd] = useState("2028-04-30");
  const [yrError, setYrError] = useState<string | null>(null);

  const [renameYearFor, setRenameYearFor] = useState<AcademicYearResponse | null>(null);
  const [renameLabel, setRenameLabel] = useState("");
  const [renameError, setRenameError] = useState<string | null>(null);

  const [confirmAction, setConfirmAction] = useState<{ year: AcademicYearResponse; target: "ACTIVE" | "ARCHIVED" } | null>(null);
  const [yearError, setYearError] = useState<ApiClientError | null>(null);
  const [deleteYearTarget, setDeleteYearTarget] = useState<AcademicYearResponse | null>(null);

  const [termModal, setTermModal] = useState<{ year: AcademicYearResponse; term: AcademicTermResponse | null } | null>(null);
  const [termName, setTermName] = useState("Term 1");
  const [termStart, setTermStart] = useState("");
  const [termEnd, setTermEnd] = useState("");
  const [termError, setTermError] = useState<string | null>(null);
  const [deleteTermTarget, setDeleteTermTarget] = useState<{ year: AcademicYearResponse; term: AcademicTermResponse } | null>(null);

  const createYearMut = useMutation({
    mutationFn: () => schoolApi.createYear({ label: yrLabel.trim(), startDate: yrStart, endDate: yrEnd }),
    onSuccess: (res) => {
      setNewYearOpen(false);
      setYrError(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({ tone: "success", title: `Academic year ${res.data.label} created.` });
    },
    onError: (err) => setYrError(err instanceof ApiClientError ? err.message : "Could not create academic year."),
  });

  const renameYearMut = useMutation({
    mutationFn: async () => {
      const fresh = await schoolApi.getYear(renameYearFor!.id);
      return schoolApi.updateYear(renameYearFor!.id, { label: renameLabel.trim() }, fresh.etag);
    },
    onSuccess: (res) => {
      setRenameYearFor(null);
      setRenameError(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "academic-years"] });
      notify({ tone: "success", title: `Academic year renamed to ${res.data.label}.` });
    },
    onError: (err) => setRenameError(err instanceof ApiClientError ? err.message : "Could not rename academic year."),
  });

  const transitionYearMut = useMutation({
    mutationFn: async ({ year, target }: { year: AcademicYearResponse; target: "ACTIVE" | "ARCHIVED" }) => {
      const fresh = await schoolApi.getYear(year.id);
      return schoolApi.updateYear(year.id, { status: target }, fresh.etag);
    },
    onSuccess: (res, vars) => {
      setConfirmAction(null);
      setYearError(null);
      if (vars.target === "ACTIVE") setSelectedYearId(res.data.id);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({
        tone: "success",
        title: vars.target === "ACTIVE" ? `${res.data.label} is now the active academic year.` : `${res.data.label} archived.`,
      });
    },
    onError: (err) => {
      setConfirmAction(null);
      setYearError(err instanceof ApiClientError ? err : null);
    },
  });

  const deleteYearMut = useMutation({
    mutationFn: (yearId: string) => dataManagementApi.deleteAcademicYear(yearId),
    onSuccess: () => {
      const deletedId = deleteYearTarget?.id;
      setDeleteYearTarget(null);
      setYearError(null);
      if (deletedId && deletedId === selectedYearId) {
        setSelectedYearId("");
      }
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({ tone: "success", title: "Empty academic year deleted." });
    },
    onError: (err) => {
      setDeleteYearTarget(null);
      setYearError(err instanceof ApiClientError ? err : null);
    },
  });

  const saveTermMut = useMutation({
    mutationFn: () => {
      if (!termModal) throw new Error("Missing term modal state");
      const payload = { name: termName.trim(), startDate: termStart, endDate: termEnd };
      return termModal.term
        ? schoolApi.updateTerm(termModal.year.id, termModal.term.id, payload)
        : schoolApi.createTerm(termModal.year.id, payload);
    },
    onSuccess: (term) => {
      const isEdit = Boolean(termModal?.term);
      setTermModal(null);
      setTermError(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "academic-years"] });
      notify({ tone: "success", title: isEdit ? `Term "${term.name}" updated.` : `Term "${term.name}" added.` });
    },
    onError: (err) => setTermError(err instanceof ApiClientError ? err.message : "Could not save term."),
  });

  const deleteTermMut = useMutation({
    mutationFn: ({ yearId, termId }: { yearId: string; termId: string }) => schoolApi.deleteTerm(yearId, termId),
    onSuccess: () => {
      setDeleteTermTarget(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "academic-years"] });
      notify({ tone: "success", title: "Academic term deleted." });
    },
    onError: (err) => {
      setDeleteTermTarget(null);
      setYearError(err instanceof ApiClientError ? err : null);
    },
  });

  const activeYear = yearsQuery.data?.find((y) => y.status === "ACTIVE") ?? null;

  const tabs: { id: SettingsTab; label: string; icon: typeof School }[] = [
    { id: "profile", label: "School profile", icon: School },
    { id: "years", label: "Academic year", icon: Calendar },
    { id: "preferences", label: "Scheduling preferences", icon: SlidersHorizontal },
    { id: "data", label: "Data management", icon: Database },
  ];

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
            Manage your school details, academic years, and scheduling defaults
          </p>
          <h1 className="mt-1 text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            School settings
          </h1>
        </div>
        <Button
          variant="outline"
          size="sm"
          onClick={() => {
            setProfileDirty(false);
            setSettingsDirty(false);
            setProfileError(null);
            setSettingsError(null);
            setYearError(null);
            void profileQuery.refetch();
            void settingsQuery.refetch();
            void yearsQuery.refetch();
          }}
        >
          <RefreshCw className="h-3.5 w-3.5" /> Refresh
        </Button>
      </div>

      {/* Section tabs */}
      <div role="tablist" aria-label="School settings sections" className="flex flex-wrap gap-1 rounded-xl border border-[var(--ism-border)] bg-[var(--ism-surface-muted)] p-1">
        {tabs.map((tab) => {
          const Icon = tab.icon;
          const active = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              role="tab"
              aria-selected={active}
              onClick={() => setActiveTab(tab.id)}
              className={`inline-flex items-center gap-2 rounded-lg px-3.5 py-2 text-[13.5px] font-medium transition cursor-pointer ${
                active
                  ? "bg-[var(--ism-surface)] text-[var(--ism-text)] shadow-xs"
                  : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
              }`}
            >
              <Icon className="h-4 w-4" />
              {tab.label}
            </button>
          );
        })}
      </div>

      {/* School Profile */}
      {activeTab === "profile" && (
        <Card className="p-5 sm:p-6">
          <div>
            <h2 className="text-[17px] font-semibold tracking-[-0.02em]">School profile</h2>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              Displayed in your workspace header and exported timetable reports.
            </p>
          </div>

          {profileError && (
            <div className="mt-4">
              <ErrorPanel
                title="Could not save school profile"
                message={profileError.message}
                correlationId={profileError.correlationId}
                onRetry={() => {
                  setProfileError(null);
                  void profileQuery.refetch();
                }}
              />
            </div>
          )}

          {profileQuery.isLoading ? (
            <div className="mt-4 grid gap-4 sm:grid-cols-2">
              {[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-10 w-full" />)}
            </div>
          ) : (
            <form
              className="mt-5 grid gap-4 sm:grid-cols-2"
              onSubmit={(e) => { e.preventDefault(); saveProfile.mutate(); }}
            >
              <Field label="School name" htmlFor="sc-name" required>
                <Input id="sc-name" value={name} onChange={(e) => { setName(e.target.value); setProfileDirty(true); }} />
              </Field>
              <Field label="Timezone" htmlFor="sc-tz" required>
                <select
                  id="sc-tz"
                  value={timezone}
                  onChange={(e) => { setTimezone(e.target.value); setProfileDirty(true); }}
                  className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
                >
                  {TIMEZONES.map((tz) => <option key={tz} value={tz}>{tz}</option>)}
                </select>
              </Field>
              <Field label="Contact email" htmlFor="sc-email">
                <Input id="sc-email" type="email" value={contactEmail} onChange={(e) => { setContactEmail(e.target.value); setProfileDirty(true); }} placeholder="office@school.edu" />
              </Field>
              <Field label="Contact phone" htmlFor="sc-phone">
                <Input id="sc-phone" value={contactPhone} onChange={(e) => { setContactPhone(e.target.value); setProfileDirty(true); }} placeholder="+91 22 0000 0000" />
              </Field>
              <div className="sm:col-span-2">
                <Field label="Address" htmlFor="sc-addr">
                  <Input id="sc-addr" value={address} onChange={(e) => { setAddress(e.target.value); setProfileDirty(true); }} placeholder="Street, city, postal code" />
                </Field>
              </div>
              <div className="flex flex-wrap items-center gap-2 sm:col-span-2">
                <Button type="submit" variant="primary" size="sm" disabled={!profileDirty} loading={saveProfile.isPending}>
                  <Save className="h-3.5 w-3.5" /> Save profile
                </Button>
                <Button type="button" variant="outline" size="sm" disabled={!profileDirty} onClick={() => { setProfileDirty(false); setProfileError(null); }}>
                  <Undo2 className="h-3.5 w-3.5" /> Cancel edits
                </Button>
              </div>
            </form>
          )}
        </Card>
      )}

      {/* Academic Years & Terms */}
      {activeTab === "years" && (
        <Card className="p-5 sm:p-6">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-[17px] font-semibold tracking-[-0.02em]">Academic years &amp; terms</h2>
              <p className="text-[13px] text-[var(--ism-text-secondary)]">
                Selecting a year changes what you are viewing without changing the active academic year.
              </p>
            </div>
            <Button variant="primary" size="sm" onClick={() => { setYrError(null); setNewYearOpen(true); }}>
              <CalendarPlus className="h-4 w-4" /> New academic year
            </Button>
          </div>

          {activeYear && (
            <div className="mt-4 flex flex-wrap items-center gap-2 rounded-lg border border-emerald-200 bg-emerald-50/70 px-3.5 py-2.5 text-[13px] dark:border-emerald-900/60 dark:bg-emerald-950/30">
              <CheckCircle2 className="h-4 w-4 text-emerald-600 dark:text-emerald-400" />
              <span>Active academic year: <strong className="font-semibold">{activeYear.label}</strong></span>
            </div>
          )}

          {yearError && (
            <div className="mt-4">
              <ErrorPanel
                title={yearError.isStaleVersion ? "This information has changed" : "Could not update academic year"}
                message={yearError.message}
                correlationId={yearError.correlationId}
                onRetry={() => {
                  setYearError(null);
                  void yearsQuery.refetch();
                }}
              />
            </div>
          )}

          <div className="mt-5 space-y-3">
            {(yearsQuery.data ?? []).length === 0 ? (
              <p className="rounded-lg border border-dashed border-[var(--ism-border-strong)] p-5 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
                No academic years yet. Create your first academic year to configure calendars, teachers, and classes.
              </p>
            ) : (
              (yearsQuery.data ?? []).map((yr) => {
                const isSelected = yr.id === selectedYearId;
                const isArchived = yr.status === "ARCHIVED";
                return (
                  <div
                    key={yr.id}
                    className="rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/45 p-4 space-y-3"
                  >
                    <div className="flex flex-wrap items-start justify-between gap-3">
                      <div>
                        <div className="flex flex-wrap items-center gap-2">
                          <h3 className="text-[15px] font-semibold text-[var(--ism-text)]">{yr.label}</h3>
                          <Badge tone={yr.status === "ACTIVE" ? "success" : isArchived ? "neutral" : "warning"}>
                            {yr.status === "ACTIVE" && <CheckCircle2 className="h-3 w-3" />}
                            {isArchived && <Lock className="h-3 w-3" />}
                            {yr.status === "ACTIVE" ? "Active" : isArchived ? "Archived" : "Draft"}
                          </Badge>
                          {isSelected && <Badge tone="brand">Currently viewing</Badge>}
                        </div>
                        <p className="mt-1 text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums">
                          {yr.startDate} to {yr.endDate}
                        </p>
                      </div>
                      <div className="flex flex-wrap items-center gap-2">
                        {!isSelected && (
                          <Button variant="outline" size="sm" onClick={() => setSelectedYearId(yr.id)}>
                            View year
                          </Button>
                        )}
                        {yr.status === "DRAFT" && (
                          <Button variant="primary" size="sm" onClick={() => setConfirmAction({ year: yr, target: "ACTIVE" })}>
                            Activate
                          </Button>
                        )}
                        {!isArchived && (
                          <>
                            <Button
                              variant="outline"
                              size="sm"
                              onClick={() => {
                                setRenameYearFor(yr);
                                setRenameLabel(yr.label);
                                setRenameError(null);
                              }}
                            >
                              <Pencil className="h-3.5 w-3.5" /> Edit
                            </Button>
                            <Button
                              variant="outline"
                              size="sm"
                              onClick={() => {
                                setTermModal({ year: yr, term: null });
                                setTermName(`Term ${yr.terms.length + 1}`);
                                setTermStart(yr.startDate);
                                setTermEnd(yr.endDate);
                                setTermError(null);
                              }}
                            >
                              <Plus className="h-3.5 w-3.5" /> Add term
                            </Button>
                            <Button variant="ghost" size="sm" onClick={() => setConfirmAction({ year: yr, target: "ARCHIVED" })}>
                              <Archive className="h-3.5 w-3.5" /> Archive
                            </Button>
                          </>
                        )}
                        {yr.status !== "ACTIVE" && (
                          <Button
                            variant="ghost"
                            size="sm"
                            aria-label={`Delete academic year ${yr.label}`}
                            onClick={() => setDeleteYearTarget(yr)}
                          >
                            <Trash2 className="h-3.5 w-3.5 text-[var(--ism-danger)]" />
                          </Button>
                        )}
                      </div>
                    </div>

                    {/* Terms list */}
                    <div className="flex flex-wrap gap-2">
                      {yr.terms.length === 0 ? (
                        <span className="text-[12.5px] text-[var(--ism-text-muted)]">No terms added yet.</span>
                      ) : (
                        yr.terms.map((t) => (
                          <span
                            key={t.id}
                            className="inline-flex items-center gap-1.5 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 py-1 text-[12.5px]"
                          >
                            <strong className="font-medium text-[var(--ism-text)]">{t.name}</strong>
                            <span className="text-[var(--ism-text-muted)] tabular-nums">
                              {t.startDate}–{t.endDate}
                            </span>
                            {!isArchived && (
                              <>
                                <button
                                  type="button"
                                  aria-label={`Edit term ${t.name}`}
                                  className="ml-1 text-[var(--ism-text-muted)] hover:text-[var(--ism-text)] cursor-pointer"
                                  onClick={() => {
                                    setTermModal({ year: yr, term: t });
                                    setTermName(t.name);
                                    setTermStart(t.startDate);
                                    setTermEnd(t.endDate);
                                    setTermError(null);
                                  }}
                                >
                                  <Pencil className="h-3 w-3" />
                                </button>
                                <button
                                  type="button"
                                  aria-label={`Delete term ${t.name}`}
                                  className="text-[var(--ism-text-muted)] hover:text-[var(--ism-danger)] cursor-pointer"
                                  onClick={() => setDeleteTermTarget({ year: yr, term: t })}
                                >
                                  <Trash2 className="h-3 w-3" />
                                </button>
                              </>
                            )}
                          </span>
                        ))
                      )}
                    </div>
                  </div>
                );
              })
            )}
          </div>
        </Card>
      )}

      {/* Scheduling Preferences */}
      {activeTab === "preferences" && (
        <Card className="p-5 sm:p-6">
          <div>
            <h2 className="text-[17px] font-semibold tracking-[-0.02em]">Scheduling preferences</h2>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              School-wide defaults for free periods and consecutive teaching limits.
            </p>
          </div>

          {settingsError && (
            <div className="mt-4">
              <ErrorPanel
                title="Could not save scheduling preferences"
                message={settingsError.message}
                correlationId={settingsError.correlationId}
                onRetry={() => {
                  setSettingsError(null);
                  void settingsQuery.refetch();
                }}
              />
            </div>
          )}

          <form
            className="mt-5 grid gap-4 sm:grid-cols-2"
            onSubmit={(e) => { e.preventDefault(); saveSettings.mutate(); }}
          >
            <Field label="Unused class slot policy" htmlFor="sc-unused">
              <select
                id="sc-unused"
                value={unusedPolicy}
                onChange={(e) => { setUnusedPolicy(e.target.value as UnusedSlotPolicy); setSettingsDirty(true); }}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
              >
                <option value="ALLOW_FREE_PERIODS">Allow free periods anywhere</option>
                <option value="PREFER_END_OF_DAY">Prefer free periods at end of day</option>
                <option value="REQUIRE_FULL">Require every period filled</option>
              </select>
            </Field>
            <Field label="Default max consecutive periods" htmlFor="sc-consec" hint="Whole number from 1 to 12.">
              <Input
                id="sc-consec"
                type="number"
                min={1}
                max={12}
                value={defaultMaxConsec}
                onChange={(e) => { setDefaultMaxConsec(e.target.value); setSettingsDirty(true); }}
              />
            </Field>
            <div className="sm:col-span-2">
              <label className="inline-flex items-start gap-2.5 cursor-pointer">
                <input
                  type="checkbox"
                  checked={breakResets}
                  onChange={(e) => { setBreakResets(e.target.checked); setSettingsDirty(true); }}
                  className="mt-1 h-4 w-4 rounded accent-[var(--ism-primary)]"
                />
                <span>
                  <span className="block text-[13.5px] font-medium text-[var(--ism-text)]">
                    Recess / lunch resets consecutive teaching counter
                  </span>
                  <span className="block text-[12.5px] text-[var(--ism-text-secondary)]">
                    Mandatory double blocks always stay together and never cross a break.
                  </span>
                </span>
              </label>
            </div>
            <div className="flex flex-wrap items-center gap-2 sm:col-span-2">
              <Button type="submit" variant="primary" size="sm" disabled={!settingsDirty} loading={saveSettings.isPending}>
                <Save className="h-3.5 w-3.5" /> Save preferences
              </Button>
              <Button type="button" variant="outline" size="sm" disabled={!settingsDirty} onClick={() => { setSettingsDirty(false); setSettingsError(null); }}>
                <Undo2 className="h-3.5 w-3.5" /> Cancel edits
              </Button>
            </div>
          </form>
        </Card>
      )}

      {/* Data Management Tab */}
      {activeTab === "data" && (
        <Card className="flex flex-col gap-4 border-red-200/70 p-6 sm:flex-row sm:items-center sm:justify-between dark:border-red-900/50">
          <div>
            <h2 className="text-[17px] font-semibold text-[var(--ism-text)]">Data management &amp; school reset</h2>
            <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
              Clear generated timetables, reset an academic year, reset all school data, or delete your account permanently.
            </p>
          </div>
          <Link to="/app/settings/data-management">
            <Button variant="outline" size="sm" className="border-red-300 text-red-700 hover:bg-red-50 dark:border-red-800 dark:text-red-300 dark:hover:bg-red-950/40">
              Open Data management
            </Button>
          </Link>
        </Card>
      )}

      {/* Conflict Resolution Dialogs */}
      <ConflictDialog
        open={profileConflictOpen}
        onCancel={() => setProfileConflictOpen(false)}
        onKeepChanges={() => {
          setProfileConflictOpen(false);
          void profileQuery.refetch().then((r) => {
            if (r.data?.etag) setProfileEtag(r.data.etag);
          });
        }}
        onReviewLatest={() => {
          setProfileConflictOpen(false);
          setProfileDirty(false);
          setProfileError(null);
          void profileQuery.refetch();
        }}
      />

      <ConflictDialog
        open={settingsConflictOpen}
        onCancel={() => setSettingsConflictOpen(false)}
        onKeepChanges={() => {
          setSettingsConflictOpen(false);
          void settingsQuery.refetch().then((r) => {
            if (r.data?.etag) setSettingsEtag(r.data.etag);
          });
        }}
        onReviewLatest={() => {
          setSettingsConflictOpen(false);
          setSettingsDirty(false);
          setSettingsError(null);
          void settingsQuery.refetch();
        }}
      />

      {/* New Academic Year Dialog */}
      <Dialog open={newYearOpen} onClose={() => setNewYearOpen(false)} title="Create academic year">
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); createYearMut.mutate(); }}>
          {yrError && (
            <div role="alert" className="flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
              <span>{yrError}</span>
            </div>
          )}
          <Field label="Label" htmlFor="ny-label" required>
            <Input id="ny-label" value={yrLabel} onChange={(e) => setYrLabel(e.target.value)} placeholder="e.g., 2027-2028" />
          </Field>
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Start date" htmlFor="ny-start" required>
              <Input id="ny-start" type="date" value={yrStart} onChange={(e) => setYrStart(e.target.value)} />
            </Field>
            <Field label="End date" htmlFor="ny-end" required>
              <Input id="ny-end" type="date" value={yrEnd} onChange={(e) => setYrEnd(e.target.value)} />
            </Field>
          </div>
          <div className="flex justify-end gap-2">
            <Button variant="outline" size="sm" onClick={() => setNewYearOpen(false)}>Cancel</Button>
            <Button type="submit" variant="primary" size="sm" loading={createYearMut.isPending}>Create year</Button>
          </div>
        </form>
      </Dialog>

      {/* Edit Academic Year Label Dialog */}
      <Dialog open={renameYearFor !== null} onClose={() => setRenameYearFor(null)} title="Edit academic year">
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); renameYearMut.mutate(); }}>
          {renameError && (
            <div role="alert" className="flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
              <span>{renameError}</span>
            </div>
          )}
          <Field label="Label" htmlFor="ry-label" required>
            <Input id="ry-label" value={renameLabel} onChange={(e) => setRenameLabel(e.target.value)} />
          </Field>
          <div className="flex justify-end gap-2">
            <Button variant="outline" size="sm" onClick={() => setRenameYearFor(null)}>Cancel</Button>
            <Button type="submit" variant="primary" size="sm" loading={renameYearMut.isPending}>Save changes</Button>
          </div>
        </form>
      </Dialog>

      {/* Confirm Activate / Archive */}
      <Dialog
        open={confirmAction !== null}
        onClose={() => setConfirmAction(null)}
        title={confirmAction?.target === "ACTIVE" ? `Activate ${confirmAction.year.label}?` : `Archive ${confirmAction?.year.label}?`}
      >
        <p className="text-[13.5px] leading-relaxed text-[var(--ism-text-secondary)]">
          {confirmAction?.target === "ACTIVE"
            ? activeYear
              ? `Activating ${confirmAction.year.label} will archive the currently active academic year (${activeYear.label}) in read-only mode.`
              : `This marks ${confirmAction?.year.label} as your school's active academic year.`
            : `Archived academic years become read-only and cannot be reactivated or edited.`}
        </p>
        <div className="mt-5 flex justify-end gap-2">
          <Button variant="outline" size="sm" onClick={() => setConfirmAction(null)}>Cancel</Button>
          <Button
            variant={confirmAction?.target === "ARCHIVED" ? "danger" : "primary"}
            size="sm"
            loading={transitionYearMut.isPending}
            onClick={() => confirmAction && transitionYearMut.mutate(confirmAction)}
          >
            Confirm {confirmAction?.target === "ACTIVE" ? "activation" : "archive"}
          </Button>
        </div>
      </Dialog>

      {/* Delete Empty Academic Year */}
      <Dialog open={deleteYearTarget !== null} onClose={() => setDeleteYearTarget(null)} title={`Delete ${deleteYearTarget?.label ?? ""}?`}>
        <p className="text-[13.5px] text-[var(--ism-text-secondary)]">
          Only empty non-active academic years can be deleted. If classes, calendars, or timetables exist for this year, deletion will be safely blocked.
        </p>
        <div className="mt-5 flex justify-end gap-2">
          <Button variant="outline" size="sm" onClick={() => setDeleteYearTarget(null)}>Cancel</Button>
          <Button variant="danger" size="sm" loading={deleteYearMut.isPending} onClick={() => deleteYearTarget && deleteYearMut.mutate(deleteYearTarget.id)}>
            Delete year
          </Button>
        </div>
      </Dialog>

      {/* Add / Edit Term Dialog */}
      <Dialog
        open={termModal !== null}
        onClose={() => setTermModal(null)}
        title={termModal?.term ? `Edit term in ${termModal.year.label}` : `Add term to ${termModal?.year.label ?? ""}`}
      >
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); saveTermMut.mutate(); }}>
          {termError && (
            <div role="alert" className="flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
              <span>{termError}</span>
            </div>
          )}
          <Field label="Term name" htmlFor="tm-name" required>
            <Input id="tm-name" value={termName} onChange={(e) => setTermName(e.target.value)} />
          </Field>
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Start date" htmlFor="tm-start" required>
              <Input id="tm-start" type="date" value={termStart} onChange={(e) => setTermStart(e.target.value)} />
            </Field>
            <Field label="End date" htmlFor="tm-end" required>
              <Input id="tm-end" type="date" value={termEnd} onChange={(e) => setTermEnd(e.target.value)} />
            </Field>
          </div>
          <div className="flex justify-end gap-2">
            <Button variant="outline" size="sm" onClick={() => setTermModal(null)}>Cancel</Button>
            <Button type="submit" variant="primary" size="sm" loading={saveTermMut.isPending}>
              {termModal?.term ? "Save term" : "Add term"}
            </Button>
          </div>
        </form>
      </Dialog>

      {/* Delete Term Dialog */}
      <Dialog open={deleteTermTarget !== null} onClose={() => setDeleteTermTarget(null)} title={`Delete term "${deleteTermTarget?.term.name ?? ""}"?`}>
        <p className="text-[13.5px] text-[var(--ism-text-secondary)]">
          This removes the term from academic year {deleteTermTarget?.year.label}.
        </p>
        <div className="mt-5 flex justify-end gap-2">
          <Button variant="outline" size="sm" onClick={() => setDeleteTermTarget(null)}>Cancel</Button>
          <Button
            variant="danger"
            size="sm"
            loading={deleteTermMut.isPending}
            onClick={() => deleteTermTarget && deleteTermMut.mutate({ yearId: deleteTermTarget.year.id, termId: deleteTermTarget.term.id })}
          >
            Delete term
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
