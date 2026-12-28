import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { AlertCircle, CheckCircle2, ChevronRight, Sparkles, UserCheck } from "lucide-react";
import { motion } from "motion/react";
import { Badge, Card } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Field, Input } from "../../components/ui/Input";
import { useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import type { AcademicYearResponse, PrincipalProfileResponse } from "../../types/api";
import { dashboardApi } from "./dashboardApi";

interface PrincipalOnboardingCardProps {
  schoolId: string;
  selectedYear: AcademicYearResponse | null;
  principalProfile: PrincipalProfileResponse | null;
  onYearCreated: (year: AcademicYearResponse) => void;
}

const UPCOMING_STEPS = [
  "Academic calendar (working days, periods & breaks)",
  "Teachers & availability",
  "Standards and divisions",
  "Subjects and curriculum requirements",
  "Teaching assignments",
  "Scheduling rules & preferences",
  "Generation readiness review",
];

/**
 * First-time principal onboarding prioritizing the teaching preference question BEFORE
 * creating/persisting dependencies. Preserves all entered values across step transitions
 * and never silently discards user input or fakes backend persistence.
 */
export function PrincipalOnboardingCard({
  schoolId,
  selectedYear,
  principalProfile,
  onYearCreated,
}: PrincipalOnboardingCardProps) {
  const queryClient = useQueryClient();
  const { notify } = useToast();

  // Persisted draft UI state inside onboarding session (never dropped when creating year!)
  const [teachingEnabled, setTeachingEnabled] = useState<boolean>(
    principalProfile?.teachingEnabled ?? false
  );
  const [hasChosenMode, setHasChosenMode] = useState<boolean>(
    Boolean(principalProfile?.configured)
  );
  const [maxDaily, setMaxDaily] = useState<string>(
    String(principalProfile?.workloadPolicy?.maxDailyPeriods ?? 2)
  );
  const [maxWeekly, setMaxWeekly] = useState<string>(
    String(principalProfile?.workloadPolicy?.maxWeeklyPeriods ?? 7)
  );
  const [exactTarget, setExactTarget] = useState<string>(
    principalProfile?.workloadPolicy?.exactWeeklyTarget != null
      ? String(principalProfile.workloadPolicy.exactWeeklyTarget)
      : ""
  );
  const [preferredTarget, setPreferredTarget] = useState<string>(
    principalProfile?.workloadPolicy?.preferredWeeklyTarget != null
      ? String(principalProfile.workloadPolicy.preferredWeeklyTarget)
      : ""
  );

  const [yearLabel, setYearLabel] = useState("2026-2027");
  const [startDate, setStartDate] = useState("2026-06-01");
  const [endDate, setEndDate] = useState("2027-04-30");
  const [formError, setFormError] = useState<string | null>(null);

  const saveYearMutation = useMutation({
    mutationFn: async () => {
      const created = await dashboardApi.createAcademicYear({
        label: yearLabel.trim(),
        startDate,
        endDate,
      });
      const activated = await dashboardApi.updateAcademicYear(
        created.data.id,
        { status: "ACTIVE" },
        created.etag
      );
      return activated.data;
    },
    onSuccess: (year) => {
      setFormError(null);
      notify({
        tone: "success",
        title: `Academic year ${year.label} created`,
        description: "Now save your principal teaching preference below.",
      });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      onYearCreated(year);
    },
    onError: (err) => {
      setFormError(err instanceof ApiClientError ? err.message : "Could not create academic year.");
    },
  });

  const savePrincipalMutation = useMutation({
    mutationFn: async (yearId: string) => {
      const md = teachingEnabled ? Number(maxDaily) : 0;
      const mw = teachingEnabled ? Number(maxWeekly) : 0;
      if (teachingEnabled && (!Number.isInteger(md) || md < 1 || md > 24)) {
        throw new Error("Maximum daily periods must be a whole number between 1 and 24.");
      }
      if (teachingEnabled && (!Number.isInteger(mw) || mw < 1 || mw > 168)) {
        throw new Error("Maximum weekly periods must be a whole number between 1 and 168.");
      }
      if (teachingEnabled && md > mw) {
        throw new Error("Maximum daily periods cannot exceed maximum weekly periods.");
      }
      const ex = teachingEnabled && exactTarget.trim() !== "" ? Number(exactTarget) : null;
      const pf = teachingEnabled && preferredTarget.trim() !== "" ? Number(preferredTarget) : null;
      if (ex !== null && (!Number.isInteger(ex) || ex < 0 || ex > mw)) {
        throw new Error("Exact weekly target must be between 0 and maximum weekly periods.");
      }
      if (pf !== null && (!Number.isInteger(pf) || pf < 0 || pf > mw)) {
        throw new Error("Preferred weekly target must be between 0 and maximum weekly periods.");
      }

      return dashboardApi.upsertPrincipalProfile(yearId, {
        teachingEnabled,
        workloadPolicy: {
          teachingEnabled,
          maxDailyPeriods: md,
          maxWeeklyPeriods: mw,
          exactWeeklyTarget: ex,
          preferredWeeklyTarget: pf,
        },
        unavailableDays: [],
        availability: [],
      });
    },
    onSuccess: () => {
      setFormError(null);
      notify({
        tone: "success",
        title: "Principal teaching preference saved",
        description: teachingEnabled
          ? `Teaching enabled (max ${maxDaily}/day, ${maxWeekly}/week).`
          : "Saved as administration-focused (0 teaching periods).",
      });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
    },
    onError: (err) => {
      setFormError(
        err instanceof ApiClientError || err instanceof Error
          ? err.message
          : "Could not save principal profile."
      );
    },
  });

  return (
    <motion.div initial={{ opacity: 0, y: 10 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.25 }}>
      <Card className="overflow-hidden border-[var(--ism-primary)]/25">
        <div className="border-b border-[var(--ism-border)] bg-[var(--ism-primary-soft)]/50 px-5 py-4 sm:px-6">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2.5">
              <div className="inline-flex h-8 w-8 items-center justify-center rounded-lg bg-[var(--ism-primary)] text-white">
                <UserCheck className="h-4 w-4" />
              </div>
              <div>
                <h2 className="text-[16px] font-semibold tracking-[-0.02em] text-[var(--ism-text)]">
                  Principal setup checklist
                </h2>
                <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
                  Start by choosing your own teaching role, then finish your academic year setup.
                </p>
              </div>
            </div>
            <Badge tone={principalProfile?.configured ? "success" : "brand"}>
              {principalProfile?.configured ? "Principal profile saved" : "Action required"}
            </Badge>
          </div>
        </div>

        <div className="grid gap-6 p-5 sm:p-6 lg:grid-cols-[1.25fr_0.75fr]">
          <div className="space-y-6">
            {formError && (
              <div role="alert" className="flex items-start gap-2.5 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px] text-[var(--ism-text)]">
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
                <span>{formError}</span>
              </div>
            )}

            {/* Step 1: Teaching Preference FIRST */}
            <div>
              <p className="text-[13.5px] font-semibold text-[var(--ism-text)]">
                1. Will you teach classes this academic year?
              </p>
              <div className="mt-3 grid gap-2.5 sm:grid-cols-2">
                <button
                  type="button"
                  aria-pressed={hasChosenMode && teachingEnabled}
                  onClick={() => {
                    setHasChosenMode(true);
                    setTeachingEnabled(true);
                    setFormError(null);
                  }}
                  className={cn(
                    "rounded-xl border p-3.5 text-left transition-all cursor-pointer",
                    hasChosenMode && teachingEnabled
                      ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/55 ring-1 ring-[var(--ism-primary)]"
                      : "border-[var(--ism-border)] hover:border-[var(--ism-border-strong)]"
                  )}
                >
                  <p className="text-[13.5px] font-semibold text-[var(--ism-text)]">Yes, I will teach</p>
                  <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">
                    Configure daily and weekly teaching caps alongside admin time.
                  </p>
                </button>
                <button
                  type="button"
                  aria-pressed={hasChosenMode && !teachingEnabled}
                  onClick={() => {
                    setHasChosenMode(true);
                    setTeachingEnabled(false);
                    setFormError(null);
                  }}
                  className={cn(
                    "rounded-xl border p-3.5 text-left transition-all cursor-pointer",
                    hasChosenMode && !teachingEnabled
                      ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/55 ring-1 ring-[var(--ism-primary)]"
                      : "border-[var(--ism-border)] hover:border-[var(--ism-border-strong)]"
                  )}
                >
                  <p className="text-[13.5px] font-semibold text-[var(--ism-text)]">No, administration only</p>
                  <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">
                    Exclude yourself from teaching assignments (0 periods).
                  </p>
                </button>
              </div>

              {hasChosenMode && teachingEnabled && (
                <div className="mt-4 grid gap-3 rounded-xl border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/45 p-4 sm:grid-cols-2">
                  <Field label="Max daily periods" htmlFor="onb-max-daily" required>
                    <Input
                      id="onb-max-daily"
                      type="number"
                      min={1}
                      max={24}
                      value={maxDaily}
                      onChange={(e) => setMaxDaily(e.target.value)}
                    />
                  </Field>
                  <Field label="Max weekly periods" htmlFor="onb-max-weekly" required>
                    <Input
                      id="onb-max-weekly"
                      type="number"
                      min={1}
                      max={168}
                      value={maxWeekly}
                      onChange={(e) => setMaxWeekly(e.target.value)}
                    />
                  </Field>
                  <Field label="Exact weekly target (optional)" htmlFor="onb-exact">
                    <Input
                      id="onb-exact"
                      type="number"
                      min={0}
                      max={168}
                      placeholder="Leave blank if flexible"
                      value={exactTarget}
                      onChange={(e) => setExactTarget(e.target.value)}
                    />
                  </Field>
                  <Field label="Preferred weekly load (optional)" htmlFor="onb-pref">
                    <Input
                      id="onb-pref"
                      type="number"
                      min={0}
                      max={168}
                      placeholder="Soft target only"
                      value={preferredTarget}
                      onChange={(e) => setPreferredTarget(e.target.value)}
                    />
                  </Field>
                </div>
              )}
            </div>

            {/* Step 2: Create Academic Year if missing */}
            {!selectedYear ? (
              <div className="rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/60 p-4 space-y-3">
                <div>
                  <p className="text-[13.5px] font-semibold text-[var(--ism-text)]">
                    2. Create your first academic year
                  </p>
                  <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
                    Your teaching preference above is kept safely while you create the academic year.
                  </p>
                </div>
                <div className="grid gap-3 sm:grid-cols-3">
                  <Field label="Label" htmlFor="onb-year-label" required>
                    <Input id="onb-year-label" value={yearLabel} onChange={(e) => setYearLabel(e.target.value)} />
                  </Field>
                  <Field label="Start date" htmlFor="onb-year-start" required>
                    <Input id="onb-year-start" type="date" value={startDate} onChange={(e) => setStartDate(e.target.value)} />
                  </Field>
                  <Field label="End date" htmlFor="onb-year-end" required>
                    <Input id="onb-year-end" type="date" value={endDate} onChange={(e) => setEndDate(e.target.value)} />
                  </Field>
                </div>
                <Button
                  variant="primary"
                  size="sm"
                  loading={saveYearMutation.isPending}
                  onClick={() => saveYearMutation.mutate()}
                >
                  Create & activate academic year <ChevronRight className="h-3.5 w-3.5" />
                </Button>
              </div>
            ) : (
              <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--ism-border)] bg-[var(--ism-bg)]/60 px-4 py-3">
                <div className="text-[13px]">
                  <span className="text-[var(--ism-text-secondary)]">Academic year ready: </span>
                  <strong className="text-[var(--ism-text)]">{selectedYear.label}</strong>
                </div>
                <Button
                  variant="primary"
                  size="sm"
                  disabled={!hasChosenMode}
                  loading={savePrincipalMutation.isPending}
                  onClick={() => savePrincipalMutation.mutate(selectedYear.id)}
                >
                  <Sparkles className="h-3.5 w-3.5" /> Save principal preference
                </Button>
              </div>
            )}
          </div>

          {/* Upcoming Guided Steps */}
          <div className="rounded-xl border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 p-4">
            <p className="text-[12.5px] font-semibold uppercase tracking-[0.04em] text-[var(--ism-text-muted)]">
              Next setup stages
            </p>
            <ol className="mt-3 space-y-2.5 text-[13px] text-[var(--ism-text-secondary)]">
              {UPCOMING_STEPS.map((label, i) => (
                <li key={label} className="flex items-start gap-2.5">
                  <span className="mt-0.5 inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-full border border-[var(--ism-border-strong)] bg-[var(--ism-surface)] text-[10.5px] font-semibold text-[var(--ism-text-muted)] tabular-nums">
                    {i + 1}
                  </span>
                  <span className="leading-snug">{label}</span>
                </li>
              ))}
            </ol>
            {principalProfile?.configured && (
              <div className="mt-4 flex items-center gap-1.5 text-[12.5px] font-medium text-[var(--ism-success)]">
                <CheckCircle2 className="h-4 w-4" /> Ready to proceed as management screens roll out.
              </div>
            )}
          </div>
        </div>
      </Card>
    </motion.div>
  );
}
