/**
 * Strict DTO contracts for Phase 15.5 / F5 asynchronous timetable generation jobs,
 * alternatives, placements, and V11 immutable historical display metadata.
 */

export type ExecutionMode = "FEASIBILITY_ONLY" | "TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE";

export type GenerationJobStatus =
  | "QUEUED"
  | "RUNNING"
  | "CANCEL_REQUESTED"
  | "CANCELLED"
  | "SUCCEEDED"
  | "PARTIALLY_SUCCEEDED"
  | "INFEASIBLE"
  | "TIMED_OUT"
  | "FAILED";

export type GenerationTerminationReason =
  | "NATURAL_COMPLETION"
  | "TIME_LIMIT_EXCEEDED"
  | "EXHAUSTED_SEARCH_SPACE"
  | "CANCELLED_BY_USER"
  | "INVALID_INPUT"
  | "SOLVER_ERROR"
  | "WORKER_CRASH_EXHAUSTED";

export type GenerationStage =
  | "QUEUED"
  | "VALIDATING_INPUT"
  | "SOLVING"
  | "OPTIMIZING"
  | "VALIDATING_OUTPUT"
  | "PERSISTING"
  | "DONE";

export const ACTIVE_JOB_STATUSES = new Set<GenerationJobStatus>([
  "QUEUED",
  "RUNNING",
  "CANCEL_REQUESTED",
]);

export function isActiveJobStatus(status: GenerationJobStatus | undefined | null): boolean {
  return Boolean(status && ACTIVE_JOB_STATUSES.has(status));
}

export function isTerminalJobStatus(status: GenerationJobStatus | undefined | null): boolean {
  return Boolean(status && !ACTIVE_JOB_STATUSES.has(status));
}

export interface SubmitGenerationJobRequest {
  academicYearId: string;
  expectedConfigRevision?: number;
  requestedAlternatives: number;
  executionMode: ExecutionMode;
  timeBudgetSeconds: number;
  randomSeed?: number;
}

export interface GenerationJobResponse {
  jobId: string;
  academicYearId: string;
  status: GenerationJobStatus;
  terminationReason: GenerationTerminationReason | null;
  stage: GenerationStage;
  executionMode: ExecutionMode;
  requestedAlternatives: number;
  returnedAlternatives: number;
  timeBudgetSeconds: number;
  randomSeed: number;
  snapshotConfigRevision: number;
  snapshotCalendarRevision: number;
  currentConfigRevision: number;
  stale: boolean;
  attemptCount: number;
  maxAttempts: number;
  duplicatesRejected: number;
  invalidCandidatesRejected: number;
  timeToFirstFeasibleMs: number | null;
  totalDurationMs: number | null;
  avgPairwiseDiversityPct: number | null;
  minPairwiseDiversityPct: number | null;
  failureCode: string | null;
  safeMessage: string | null;
  cancelRequestedAt: string | null;
  startedAt: string | null;
  completedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface GenerationJobPageResponse {
  items: GenerationJobResponse[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface SoftPenaltyItem {
  constraintId?: string;
  variableRawPenalty?: number;
  constantRawPenalty?: number;
  rawPenalty?: number;
  weight: number;
  weightedPenalty: number;
  applicableEntityCount?: number;
  /** Optional fallback fields if an older payload uses compact names. */
  code?: string;
  label?: string;
  rawUnits?: number;
}

export const SOFT_CONSTRAINT_LABELS: Record<string, string> = {
  CON_S01: "Balanced daily workload",
  CON_S02: "Teacher idle gaps",
  CON_S03: "Subject day spread",
  CON_S04: "Preferred slot placement",
  CON_S05: "Avoid restricted slots",
  CON_S06: "Teacher prefs & target",
  CON_S07: "Free-period balance",
  CON_S09: "Avoid back-to-back repeats",
};

export interface GenerationAlternativeSummaryResponse {
  alternativeId: string;
  alternativeCode: string;
  rank: number;
  seed: number;
  canonicalHash: string;
  solverStatus: string;
  optimalProven: boolean;
  valid: boolean;
  hardViolationCount: number;
  qualityScore: number | null;
  initialQualityScore: number | null;
  generationDurationMs: number;
  mutableLessonCount: number;
  minChangedPlacements: number;
  minDiversityPct: number;
  avgDiversityPct: number;
  stale: boolean;
  qualityBreakdown: SoftPenaltyItem[];
}

export interface GenerationAlternativeListResponse {
  jobId: string;
  jobStatus: GenerationJobStatus;
  stale: boolean;
  snapshotConfigRevision: number;
  currentConfigRevision: number;
  items: GenerationAlternativeSummaryResponse[];
}

export interface ScheduledLesson {
  assignmentId: string;
  classSectionId: string;
  subjectId: string;
  teacherId: string;
  dayId: string;
  startSlotId: string;
  durationPeriods: number;
  occupiedSlotIds: string[];
  locked: boolean;
  roomId?: string | null;
}

export interface AlternativePlacementsResponse {
  jobId: string;
  alternativeId: string;
  alternativeCode: string;
  rank: number;
  canonicalHash: string;
  stale: boolean;
  valid: boolean;
  hardViolationCount: number;
  qualityScore: number | null;
  lessonCount: number;
  periodCount: number;
  lessons: ScheduledLesson[];
}

export interface SnapshotSlotMetadata {
  slotId: string;
  sequenceNo: number;
  teachingSequenceNo: number | null;
  breakGroupNo: number;
  slotType: "TEACHING" | "RECESS" | "LUNCH" | "ASSEMBLY" | "BLOCKED";
  label: string;
  startTime: string;
  endTime: string;
  adjacentToNextTeachingSlot: boolean;
}

export interface SnapshotDayMetadata {
  dayId: string;
  dayOfWeek: number;
  workingDay: boolean;
  slots: SnapshotSlotMetadata[];
}

export interface SnapshotClassMetadata {
  classSectionId: string;
  standardId: string;
  standardName: string;
  divisionLabel: string;
  displayName: string;
  effectiveAvailablePeriods: number;
  unavailableSlotIds: string[];
}

export interface SnapshotTeacherMetadata {
  teacherId: string;
  teacherCode: string;
  displayName: string;
  principalProfile: boolean;
  maxDailyPeriods: number;
  maxWeeklyPeriods: number;
  hardBlockedSlotIds: string[];
  adminFreeSlotIds: string[];
  preferredSlotIds: string[];
}

export interface SnapshotSubjectMetadata {
  subjectId: string;
  code: string;
  name: string;
  colorHex: string;
  category: string;
}

export interface SnapshotAssignmentMetadata {
  assignmentId: string;
  classSectionId: string;
  subjectId: string;
  teacherId: string;
  requiredPeriods: number;
  requiredSingles: number;
  requiredDoubles: number;
  lockedPeriods: number;
}

export interface GenerationDisplayMetadata {
  academicYearId: string;
  schedulingConfigRevision: number;
  calendarRevision: number;
  ruleProfileName: string;
  ruleProfileVersion: number;
  breakResetsConsecutive: boolean;
  days: SnapshotDayMetadata[];
  classes: SnapshotClassMetadata[];
  teachers: SnapshotTeacherMetadata[];
  subjects: SnapshotSubjectMetadata[];
  assignments: SnapshotAssignmentMetadata[];
}

