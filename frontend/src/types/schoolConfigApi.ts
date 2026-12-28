/**
 * Strict API DTO contracts for Phase F3 & F4 (Standards, Class Sections, Subjects,
 * Curriculum, Teacher Eligibilities, Teaching Assignments, Rule Profiles,
 * Subject Slot Preferences, and Locked Lessons).
 * Mirrors backend records verbatim; kept separate from `api.ts` for isolation.
 */

export type SubjectCategory = "CORE" | "PRACTICAL" | "ELECTIVE" | "CO_CURRICULAR";
export type RequirementScope = "STANDARD" | "CLASS_OVERRIDE";
export type SubjectSlotPreferenceType = "PREFERRED" | "AVOIDED" | "PROHIBITED";
export type SlotType = "TEACHING" | "RECESS" | "LUNCH" | "ASSEMBLY" | "BLOCKED";

// --- Standards & Class Sections ---

export interface StandardResponse {
  id: string;
  academicYearId: string;
  code: string;
  name: string;
  sortOrder: number;
  active: boolean;
  totalClassCount: number;
  activeClassCount: number;
  inactiveClassCount: number;
  versionLock: number;
}

export interface StandardListResponse {
  items: StandardResponse[];
}

export interface CreateStandardRequest {
  code: string;
  name: string;
  sortOrder: number;
}

export interface UpdateStandardRequest {
  name?: string;
  sortOrder?: number;
  active?: boolean;
}

export interface ClassSectionResponse {
  id: string;
  academicYearId: string;
  standardId: string;
  standardCode: string;
  standardName: string;
  divisionLabel: string;
  displayName: string;
  sortOrder: number;
  studentCapacity: number | null;
  homeroomLabel: string | null;
  classTeacherId: string | null;
  active: boolean;
  availabilityRevision: number;
  versionLock: number;
}

export interface ClassSectionListResponse {
  items: ClassSectionResponse[];
}

export interface CreateClassSectionRequest {
  standardId: string;
  divisionLabel: string;
  sortOrder?: number;
  studentCapacity?: number;
  homeroomLabel?: string;
  classTeacherId?: string;
}

export interface UpdateClassSectionRequest {
  divisionLabel?: string;
  sortOrder?: number;
  studentCapacity?: number;
  clearStudentCapacity?: boolean;
  homeroomLabel?: string;
  clearHomeroomLabel?: boolean;
  classTeacherId?: string;
  clearClassTeacher?: boolean;
  active?: boolean;
}

export interface BulkCreateDivisionsRequest {
  prefix?: string;
  startNumber?: number;
  count?: number;
  labels?: string[];
}

export interface BulkPreviewItem {
  divisionLabel: string;
  displayName: string;
  alreadyExists: boolean;
}

export interface BulkDivisionsPreviewResponse {
  standardId: string;
  standardName: string;
  requestedCount: number;
  hasConflicts: boolean;
  items: BulkPreviewItem[];
}

export interface BulkCreateDivisionsResponse {
  standardId: string;
  standardName: string;
  createdCount: number;
  schedulingConfigRevision: number;
  items: ClassSectionResponse[];
}

export interface ClassUnavailableDayDto {
  dayOfWeek: number;
  reason?: string | null;
}

export interface ClassUnavailableSlotDto {
  timeSlotId: string;
  reason?: string | null;
}

export interface ReplaceClassUnavailabilityRequest {
  unavailableDays: ClassUnavailableDayDto[];
  unavailableSlots: ClassUnavailableSlotDto[];
}

export interface ClassAvailabilityGridSlotDto {
  timeSlotId: string;
  sequenceNo: number;
  teachingSequenceNo: number | null;
  breakGroupNo: number;
  slotType: SlotType;
  label: string;
  startTime: string;
  endTime: string;
  unavailable: boolean;
  reason: string | null;
}

export interface ClassAvailabilityGridDayDto {
  dayOfWeek: number;
  workingDay: boolean;
  wholeDayUnavailable: boolean;
  wholeDayReason: string | null;
  slots: ClassAvailabilityGridSlotDto[];
}

export interface ClassUnavailabilityResponse {
  classSectionId: string;
  academicYearId: string;
  calendarRevision: number;
  availabilityRevision: number;
  schedulingConfigRevision: number;
  unavailableDays: ClassUnavailableDayDto[];
  unavailableSlots: ClassUnavailableSlotDto[];
  grid: ClassAvailabilityGridDayDto[];
}

export interface ClassCapacityDailyBreakdown {
  dayOfWeek: number;
  workingDay: boolean;
  teachingPeriods: number;
  unavailableTeachingPeriods: number;
  effectiveAvailablePeriods: number;
  maxConsecutiveBlockLength: number;
  adjacentTeachingPairs: number;
  maxDisjointDoubleBlocks: number;
}

export interface ClassCapacityResponse {
  classSectionId: string;
  displayName: string;
  academicYearId: string;
  calendarRevision: number;
  availabilityRevision: number;
  totalTeachingPeriods: number;
  totalUnavailablePeriods: number;
  effectiveAvailablePeriods: number;
  maxConsecutiveBlockLength: number;
  totalAdjacentTeachingPairs: number;
  totalMaxDisjointDoubleBlocks: number;
  subjectDemandStatus: string;
  dailyBreakdowns: ClassCapacityDailyBreakdown[];
}

// --- Subjects & Curriculum ---

export interface SubjectResponse {
  id: string;
  code: string;
  name: string;
  colorHex: string;
  category: SubjectCategory;
  active: boolean;
  versionLock: number;
}

export interface SubjectPageResponse {
  items: SubjectResponse[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface CreateSubjectRequest {
  code: string;
  name: string;
  colorHex: string;
  category: SubjectCategory;
}

export interface UpdateSubjectRequest {
  name?: string;
  colorHex?: string;
  category?: SubjectCategory;
  active?: boolean;
}

export interface LessonBlockDto {
  durationPeriods: number;
  count: number;
}

export interface UpsertSubjectRequirementRequest {
  weeklyPeriods: number;
  dailyMaxPeriods?: number | null;
  minDistinctDays?: number | null;
  blocks: LessonBlockDto[];
  active?: boolean;
}

export interface CurriculumDiagnostic {
  code: string;
  message: string;
  blocking: boolean;
}

export interface EffectiveSubjectRequirementResponse {
  id: string;
  source: RequirementScope;
  inherited: boolean;
  baseRequirementId: string | null;
  standardId: string;
  classSectionId: string | null;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  subjectColorHex: string;
  subjectCategory: SubjectCategory;
  weeklyPeriods: number;
  singlePeriods: number;
  doubleBlocks: number;
  dailyMaxPeriods: number | null;
  minDistinctDays: number | null;
  blocks: LessonBlockDto[];
  active: boolean;
  schedulingConfigRevision: number;
  versionLock: number;
}

export interface EffectiveSubjectRequirementListResponse {
  items: EffectiveSubjectRequirementResponse[];
}

export interface ClassCurriculumResponse {
  classSectionId: string;
  displayName: string;
  standardId: string;
  standardName: string;
  academicYearId: string;
  schedulingConfigRevision: number;
  totalRequiredPeriods: number;
  totalSinglePeriods: number;
  totalDoubleBlocks: number;
  effectiveAvailablePeriods: number;
  remainingUnallocatedPeriods: number;
  excessDemandPeriods: number;
  adjacentTeachingPairsCapacity: number;
  maxDisjointDoubleBlockCapacity: number;
  requirements: EffectiveSubjectRequirementResponse[];
  diagnostics: CurriculumDiagnostic[];
}

export interface TeacherEligibilityItemDto {
  subjectId: string;
  academicYearId?: string | null;
  standardId?: string | null;
}

export interface ReplaceTeacherEligibilitiesRequest {
  eligibilities: TeacherEligibilityItemDto[];
}

export interface TeacherEligibilitiesResponse {
  teacherId: string;
  eligibilityRevision: number;
  schedulingConfigRevision: number;
  eligibilities: TeacherEligibilityItemDto[];
}

// --- Teaching Assignments ---

export interface CreateTeachingAssignmentRequest {
  classSectionId: string;
  subjectId: string;
  teacherId: string;
}

export interface UpdateTeachingAssignmentRequest {
  teacherId: string;
}

export interface TeachingAssignmentResponse {
  id: string;
  academicYearId: string;
  classSectionId: string;
  classDisplayName: string;
  standardId: string;
  standardName: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  teacherId: string;
  teacherDisplayName: string;
  teacherCode: string;
  derivedWeeklyPeriods: number;
  derivedDoubleBlocks: number;
  commonAvailableSlots: number;
  commonMaxDisjointDoubleBlocks: number;
  valid: boolean;
  issues: string[];
  active: boolean;
  schedulingConfigRevision: number;
  versionLock: number;
}

export interface TeachingAssignmentPageResponse {
  items: TeachingAssignmentResponse[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ClassSubjectCoverageRow {
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  requiredPeriods: number;
  doubleBlocks: number;
  source: RequirementScope;
  inherited: boolean;
  assignmentId: string | null;
  teacherId: string | null;
  teacherDisplayName: string | null;
  coverageStatus: string;
  issues: string[];
}

export interface ClassCoverageSummary {
  classSectionId: string;
  displayName: string;
  standardId: string;
  standardName: string;
  totalRequiredPeriods: number;
  coveredPeriods: number;
  unassignedPeriods: number;
  invalidAssignmentPeriods: number;
  requiredSubjectCount: number;
  coveredSubjectCount: number;
  missingSubjectCount: number;
  coverageStatus: string;
  subjects: ClassSubjectCoverageRow[];
}

export interface UnassignedRequirement {
  classSectionId: string;
  classDisplayName: string;
  standardId: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  requiredPeriods: number;
  doubleBlocks: number;
}

export interface TeacherWorkloadReconciliation {
  teacherId: string;
  displayName: string;
  teacherCode: string;
  principalProfile: boolean;
  active: boolean;
  policyConfigured: boolean;
  teachingEnabled: boolean;
  maxWeeklyPeriods: number;
  maxDailyPeriods: number;
  exactWeeklyTarget: number | null;
  preferredWeeklyTarget: number | null;
  effectiveWeeklyUpperBound: number;
  assignedWeeklyPeriods: number;
  remainingAssignableCapacity: number;
  excessAssignedDemand: number;
  remainingToExactTarget: number | null;
  assignedClassCount: number;
  assignedSubjectCount: number;
  assignedDoubleBlocks: number;
  overloaded: boolean;
  exactTargetUnmet: boolean;
  diagnostics: string[];
}

export interface FullAssignmentCoverageResponse {
  academicYearId: string;
  schedulingConfigRevision: number;
  totalRequiredPeriods: number;
  totalValidAssignedPeriods: number;
  totalUnassignedPeriods: number;
  totalInvalidAssignmentPeriods: number;
  invalidAssignmentCount: number;
  fullyCoveredClasses: number;
  partiallyCoveredClasses: number;
  unassignedClasses: number;
  overloadedTeacherCount: number;
  teachersBelowExactTargetCount: number;
  coverageComplete: boolean;
  feasibilityNotice: string;
  classes: ClassCoverageSummary[];
  unassignedRequirements: UnassignedRequirement[];
  teachers: TeacherWorkloadReconciliation[];
  invalidAssignments: TeachingAssignmentResponse[];
}

export interface EligibleTeacherCandidateDto {
  teacherId: string;
  displayName: string;
  teacherCode: string;
  principalProfile: boolean;
  active: boolean;
  policyConfigured: boolean;
  teachingEnabled: boolean;
  eligible: boolean;
  effectiveWeeklyUpperBound: number;
  currentAssignedWeeklyPeriods: number;
  remainingCapacity: number;
  projectedAssignedWeeklyPeriods: number;
  projectedRemainingCapacity: number;
  exactWeeklyTarget: number | null;
  preferredWeeklyTarget: number | null;
  commonAvailableSlots: number;
  commonMaxDisjointDoubleBlocks: number;
  maxAssignableInCommonSlots: number;
  assignable: boolean;
  blockingReasons: string[];
  warnings: string[];
}

export interface EligibleTeacherCandidateListResponse {
  academicYearId: string;
  classSectionId: string;
  classDisplayName: string;
  standardId: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  requiredWeeklyPeriods: number;
  requiredDoubleBlocks: number;
  advisoryOnly: boolean;
  candidates: EligibleTeacherCandidateDto[];
}

// --- Scheduling Rules, Subject Slot Preferences & Locked Lessons ---

export interface SoftWeightsDto {
  balancedDailyLoad: number;
  minimizeTeacherGaps: number;
  subjectDistribution: number;
  preferredMorningSubjects: number;
  avoidLateSubjects: number;
  preferredTeacherPeriods: number;
  balancedFreeSpread: number;
  avoidAdjacentSingles: number;
}

export interface CreateRuleProfileRequest {
  name: string;
  weights: SoftWeightsDto;
  activateAsDefault?: boolean;
}

export interface UpdateRuleProfileRequest {
  name: string;
  weights: SoftWeightsDto;
}

export interface RuleProfileResponse {
  id: string;
  academicYearId: string;
  name: string;
  isDefault: boolean;
  persisted: boolean;
  weights: SoftWeightsDto;
  immutableHardConstraints: string[];
  deferredSoftConstraints: string[];
  profileVersion: number;
  schedulingConfigRevision: number;
  versionLock: number;
}

export interface RuleProfileListResponse {
  items: RuleProfileResponse[];
}

export interface SubjectSlotPrefItemDto {
  timeSlotId: string;
  preferenceType: SubjectSlotPreferenceType;
  reason?: string | null;
}

export interface ReplaceSubjectSlotPrefsRequest {
  preferences: SubjectSlotPrefItemDto[];
}

export interface EffectiveSubjectSlotPrefDto {
  timeSlotId: string;
  dayOfWeek: number;
  sequenceNo: number;
  label: string;
  preferenceType: SubjectSlotPreferenceType;
  source: string;
  inherited: boolean;
  reason: string | null;
}

export interface SubjectSlotPrefsResponse {
  academicYearId: string;
  scope: string;
  standardId: string | null;
  classSectionId: string | null;
  subjectId: string;
  preferenceRevision: number;
  calendarRevision: number;
  schedulingConfigRevision: number;
  directPreferences: SubjectSlotPrefItemDto[];
  effectivePreferences: EffectiveSubjectSlotPrefDto[];
}

export interface CreateLockedLessonRequest {
  teachingAssignmentId: string;
  startTimeSlotId: string;
  durationPeriods: number;
  lockReason?: string | null;
}

export interface MoveLockedLessonRequest {
  startTimeSlotId: string;
  durationPeriods: number;
  lockReason?: string | null;
}

export interface LockedLessonResponse {
  id: string;
  academicYearId: string;
  teachingAssignmentId: string;
  classSectionId: string;
  classDisplayName: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  teacherId: string;
  teacherDisplayName: string;
  startTimeSlotId: string;
  dayOfWeek: number;
  startSequenceNo: number;
  durationPeriods: number;
  occupiedSlotIds: string[];
  lockReason: string | null;
  valid: boolean;
  issues: string[];
  assignmentRemainingSingles: number;
  assignmentRemainingDoubles: number;
  assignmentRemainingPeriods: number;
  schedulingConfigRevision: number;
  versionLock: number;
}

export interface LockedLessonListResponse {
  academicYearId: string;
  schedulingConfigRevision: number;
  lockedLessonCount: number;
  lockedSingleCount: number;
  lockedDoubleBlockCount: number;
  totalLockedPeriods: number;
  totalRemainingPeriods: number;
  invalidLockCount: number;
  classCollisionCount: number;
  teacherCollisionCount: number;
  items: LockedLessonResponse[];
}
