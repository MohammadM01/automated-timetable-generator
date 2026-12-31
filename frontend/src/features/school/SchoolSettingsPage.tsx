import { useEffect, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AlertCircle, Archive, CalendarPlus, CheckCircle2, Lock, Plus, RefreshCw, Save, Undo2 } from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { useAuth } from "../auth/AuthProvider";
import type { AppShellContext } from "../../app/layouts/AppShell";
import type { AcademicYearResponse, UnusedSlotPolicy } from "../../types/api";
import { schoolApi } from "./schoolApi";

const TIMEZONES = [
  "Asia/Kolkata", "Asia/Dubai", "Europe/London", "Europe/Berlin",
  "America/New_York", "America/Chicago", "America/Los_Angeles",
  "Asia/Singapore", "Australia/Sydney", "UTC",
];

export default function SchoolSettingsPage() {
  const { user, refreshSession } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const { notify } = useToast();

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
      queryClient.setQueryData(["school", schoolId, "profile"], res);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      await refreshSession(); // Update school name in top bar immediately
      notify({ tone: "success", title: "School profile saved" });
    },
    onError: (err) => setProfileError(err instanceof ApiClientError ? err : null),
  });

  // ---- Scheduling Settings ----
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
      queryClient.setQueryData(["school", schoolId, "settings"], res);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      notify({ tone: "success", title: "Scheduling settings saved" });
    },
    onError: (err) => setSettingsError(err instanceof ApiClientError ? err : null),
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

  const [confirmAction, setConfirmAction] = useState<{ year: AcademicYearResponse; target: "ACTIVE" | "ARCHIVED" } | null>(null);
  const [termOpenFor, setTermOpenFor] = useState<AcademicYearResponse | null>(null);
  const [termName, setTermName] = useState("Term 1");
  const [termStart, setTermStart] = useState("");
  const [termEnd, setTermEnd] = useState("");
  const [termError, setTermError] = useState<string | null>(null);

  const createYearMut = useMutation({
    mutationFn: () => schoolApi.createYear({ label: yrLabel.trim(), startDate: yrStart, endDate: yrEnd }),
    onSuccess: (res) => {
      setNewYearOpen(false);
      setYrError(null);
      setSelectedYearId(res.data.id);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({ tone: "success", title: `Academic year ${res.data.label} created` });
    },
    onError: (err) => setYrError(err instanceof ApiClientError ? err.message : "Could not create year."),
  });

  const transitionYearMut = useMutation({
    mutationFn: async ({ year, target }: { year: AcademicYearResponse; target: "ACTIVE" | "ARCHIVED" }) => {
      const fresh = await schoolApi.getYear(year.id);
      return schoolApi.updateYear(year.id, { status: target }, fresh.etag);
    },
    onSuccess: (res, vars) => {
      setConfirmAction(null);
      if (vars.target === "ACTIVE") setSelectedYearId(res.data.id);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({
        tone: "success",
        title: vars.target === "ACTIVE" ? `${res.data.label} activated` : `${res.data.label} archived`,
      });
    },
    onError: (err) => {
      setConfirmAction(null);
      notify({
        tone: "danger",
        title: "Status update failed",
        description: err instanceof ApiClientError ? err.message : "Please refresh and try again.",
      });
    },
  });

  const createTermMut = useMutation({
    mutationFn: () =>
      schoolApi.createTerm(termOpenFor!.id, {
        name: termName.trim(),
        startDate: termStart,
        endDate: termEnd,
      }),
    onSuccess: (term) => {
      setTermOpenFor(null);
      setTermError(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "academic-years"] });
      notify({ tone: "success", title: `Term "${term.name}" added` });
    },
    onError: (err) => setTermError(err instanceof ApiClientError ? err.message : "Could not add term."),
  });

  const activeYear = yearsQuery.data?.find((y) => y.status === "ACTIVE") ?? null;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
            School configuration · Profile, scheduling defaults, academic years &amp; terms
          </p>
          <h1 className="mt-1 text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            School settings
          </h1>
        </div>
        <Button variant="outline" size="sm" onClick={() => {
          setProfileDirty(false);
          setSettingsDirty(false);
          void profileQuery.refetch();
          void settingsQuery.refetch();
          void yearsQuery.refetch();
        }}>
          <RefreshCw className="h-3.5 w-3.5" /> Reload
        </Button>
      </div>

      {/* School Profile */}
      <Card className="p-5 sm:p-6">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-[17px] font-semibold tracking-[-0.02em]">School profile</h2>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              Visible in your workspace header and exported timetable headers.
            </p>
          </div>
          {profileEtag && <Badge tone="neutral">{profileEtag.replace(/"/g, "")}</Badge>}
        </div>

        {profileError && (
          <div className="mt-4">
            <ErrorPanel
              title={profileError.isStaleVersion ? "Profile changed in another tab" : "Could not save profile"}
              message={profileError.message}
              correlationId={profileError.correlationId}
              onRetry={() => {
                setProfileDirty(false);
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

      {/* Scheduling Defaults */}
      <Card className="p-5 sm:p-6">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-[17px] font-semibold tracking-[-0.02em]">Scheduling defaults</h2>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              School-wide defaults for unused periods and consecutive teaching counts.
            </p>
          </div>
          {settingsEtag && <Badge tone="neutral">{settingsEtag.replace(/"/g, "")}</Badge>}
        </div>

        {settingsError && (
          <div className="mt-4">
            <ErrorPanel
              title={settingsError.isStaleVersion ? "Settings changed in another tab" : "Could not save settings"}
              message={settingsError.message}
              correlationId={settingsError.correlationId}
              onRetry={() => {
                setSettingsDirty(false);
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
                  Does not allow mandatory double blocks to cross breaks — double blocks must always remain contiguous.
                </span>
              </span>
            </label>
          </div>
          <div className="flex flex-wrap items-center gap-2 sm:col-span-2">
            <Button type="submit" variant="primary" size="sm" disabled={!settingsDirty} loading={saveSettings.isPending}>
              <Save className="h-3.5 w-3.5" /> Save scheduling settings
            </Button>
            <Button type="button" variant="outline" size="sm" disabled={!settingsDirty} onClick={() => { setSettingsDirty(false); setSettingsError(null); }}>
              <Undo2 className="h-3.5 w-3.5" /> Reset
            </Button>
          </div>
        </form>
      </Card>

      {/* Academic Years & Terms */}
      <Card className="p-5 sm:p-6">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-[17px] font-semibold tracking-[-0.02em]">Academic years &amp; terms</h2>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              Switching the viewing year never changes which year is active. Activating a year archives any previously active year.
            </p>
          </div>
          <Button variant="primary" size="sm" onClick={() => { setYrError(null); setNewYearOpen(true); }}>
            <CalendarPlus className="h-4 w-4" /> New academic year
          </Button>
        </div>

        <div className="mt-5 space-y-3">
          {(yearsQuery.data ?? []).length === 0 ? (
            <p className="rounded-lg border border-dashed border-[var(--ism-border-strong)] p-5 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
              No academic years yet. Create your first academic year to configure calendars, teachers, and workloads.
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
                          {yr.status}
                        </Badge>
                        {isSelected && <Badge tone="brand">Currently viewing</Badge>}
                      </div>
                      <p className="mt-1 text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums">
                        {yr.startDate} → {yr.endDate} · Calendar revision r{yr.calendarRevision}
                      </p>
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                      {!isSelected && (
                        <Button variant="outline" size="sm" onClick={() => setSelectedYearId(yr.id)}>
                          Select
                        </Button>
                      )}
                      {yr.status === "DRAFT" && (
                        <Button variant="primary" size="sm" onClick={() => setConfirmAction({ year: yr, target: "ACTIVE" })}>
                          Activate
                        </Button>
                      )}
                      {!isArchived && (
                        <>
                          <Button variant="outline" size="sm" onClick={() => {
                            setTermOpenFor(yr);
                            setTermStart(yr.startDate);
                            setTermEnd(yr.endDate);
                            setTermError(null);
                          }}>
                            <Plus className="h-3.5 w-3.5" /> Add term
                          </Button>
                          <Button variant="ghost" size="sm" onClick={() => setConfirmAction({ year: yr, target: "ARCHIVED" })}>
                            <Archive className="h-3.5 w-3.5" /> Archive
                          </Button>
                        </>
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
                        </span>
                      ))
                    )}
                  </div>
                </div>
              );
            })
          )}
        </div>
        <p className="mt-3 text-[12px] text-[var(--ism-text-muted)]">
          Note: The current backend API supports creating and viewing academic terms; term editing and deletion are not yet implemented.
        </p>
      </Card>

      {/* New Academic Year Dialog */}
      <Dialog open={newYearOpen} onClose={() => setNewYearOpen(false)} title="Create academic year">
        <form
          className="space-y-4"
          onSubmit={(e) => { e.preventDefault(); createYearMut.mutate(); }}
        >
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

      {/* Confirm Activate / Archive */}
      <Dialog
        open={confirmAction !== null}
        onClose={() => setConfirmAction(null)}
        title={confirmAction?.target === "ACTIVE" ? `Activate ${confirmAction.year.label}?` : `Archive ${confirmAction?.year.label}?`}
      >
        <p className="text-[13.5px] leading-relaxed text-[var(--ism-text-secondary)]">
          {confirmAction?.target === "ACTIVE"
            ? activeYear
              ? `Activating ${confirmAction.year.label} will permanently archive the currently active academic year (${activeYear.label}) in read-only mode.`
              : `This marks ${confirmAction?.year.label} as your school's active academic year.`
            : `Archived academic years become permanently read-only and cannot be reactivated or edited.`}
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

      {/* Add Term Dialog */}
      <Dialog open={termOpenFor !== null} onClose={() => setTermOpenFor(null)} title={`Add term to ${termOpenFor?.label ?? ""}`}>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); createTermMut.mutate(); }}>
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
            <Button variant="outline" size="sm" onClick={() => setTermOpenFor(null)}>Cancel</Button>
            <Button type="submit" variant="primary" size="sm" loading={createTermMut.isPending}>Add term</Button>
          </div>
        </form>
      </Dialog>

      {/* Data Management Link Card */}
      <Card className="flex flex-col gap-3 border-red-200/70 p-5 sm:flex-row sm:items-center sm:justify-between dark:border-red-900/50">
        <div>
          <h2 className="text-[15px] font-semibold text-[var(--ism-text)]">Data management &amp; school reset</h2>
          <p className="mt-0.5 text-[13px] text-[var(--ism-text-secondary)]">
            Clear generated timetables, reset an academic year, reset all school data, or delete your account permanently.
          </p>
        </div>
        <Link to="/app/settings/data-management">
          <Button variant="outline" size="sm" className="border-red-300 text-red-700 hover:bg-red-50 dark:border-red-800 dark:text-red-300 dark:hover:bg-red-950/40">
            Open Data management
          </Button>
        </Link>
      </Card>
    </div>
  );
}
