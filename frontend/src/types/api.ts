/*
 * Strict TypeScript API contracts matching iSM Timetables Spring Boot DTOs verbatim.
 */

export type MembershipRole = "PRINCIPAL";
export type MembershipStatus = "ACTIVE" | "SUSPENDED" | "REVOKED";
export type AcademicYearStatus = "DRAFT" | "ACTIVE" | "ARCHIVED";

export interface CsrfTokenResponse {
  headerName: string;
  cookieName: string;
  token: string;
}

export interface MembershipResponse {
  membershipId: string;
  schoolId: string;
  schoolName: string;
  role: MembershipRole;
  status: MembershipStatus;
}

export interface CurrentUserResponse {
  userId: string;
  email: string;
  fullName: string;
  membership: MembershipResponse;
}

export interface RegisterSchoolRequest {
  schoolName: string;
  timezone: string;
  principalName: string;
  email: string;
  password: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface FieldViolation {
  field: string;
  code: string;
  message: string;
}

export interface ProblemDetailPayload {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  errorCode?: string;
  correlationId?: string;
  fieldErrors?: FieldViolation[];
}

export interface SchoolProfileResponse {
  schoolId: string;
  name: string;
  address: string | null;
  contactEmail: string | null;
  contactPhone: string | null;
  timezone: string;
  logoUrl: string | null;
  schedulingConfigRevision: number;
  versionLock: number;
}

export interface DiagnosticItem {
  category: string;
  status: string;
  message: string;
  blocking: boolean;
}

export interface ConfigCompletenessResponse {
  schedulingConfigRevision: number;
  readyForGeneration: boolean;
  activeAcademicYearId: string | null;
  weeklyTeachingCapacity: number;
  missingSteps: string[];
  blockingIssues: string[];
  nextRecommendedAction: string | null;
  items: DiagnosticItem[];
}

export interface AcademicTermResponse {
  id: string;
  name: string;
  startDate: string;
  endDate: string;
  sortOrder: number;
}

export interface AcademicYearResponse {
  id: string;
  label: string;
  startDate: string;
  endDate: string;
  status: AcademicYearStatus;
  terms: AcademicTermResponse[];
  calendarRevision: number;
  versionLock: number;
}

export interface AcademicYearListResponse {
  items: AcademicYearResponse[];
}

export interface CreateAcademicYearRequest {
  label: string;
  startDate: string;
  endDate: string;
}

export interface UpdateAcademicYearRequest {
  label?: string;
  status?: AcademicYearStatus;
}

export interface CapacityDiagnostic {
  severity: string;
  code: string;
  message: string;
}

export interface WorkloadPolicyResponse {
  teacherId: string;
  academicYearId: string;
  configured: boolean;
  teachingEnabled: boolean;
  maxDailyPeriods: number;
  maxWeeklyPeriods: number;
  exactWeeklyTarget: number | null;
  preferredWeeklyTarget: number | null;
  minFreePeriodsPerDay: number | null;
  minFreePeriodsPerWeek: number | null;
  maxConsecutivePeriods: number | null;
  effectiveWeeklyUpperBound: number;
  diagnostics: CapacityDiagnostic[];
  schedulingConfigRevision: number;
  versionLock: number;
}

export interface UpsertWorkloadPolicyRequest {
  teachingEnabled: boolean;
  maxDailyPeriods: number;
  maxWeeklyPeriods: number;
  exactWeeklyTarget?: number | null;
  preferredWeeklyTarget?: number | null;
  minFreePeriodsPerDay?: number | null;
  minFreePeriodsPerWeek?: number | null;
  maxConsecutivePeriods?: number | null;
}

export interface PrincipalProfileResponse {
  configured: boolean;
  teacherId: string | null;
  academicYearId: string;
  teachingEnabled: boolean;
  workloadPolicy: WorkloadPolicyResponse | null;
  effectiveWeeklyUpperBound: number;
  diagnostics: CapacityDiagnostic[];
}

export interface UpsertPrincipalProfileRequest {
  teachingEnabled: boolean;
  workloadPolicy: UpsertWorkloadPolicyRequest;
  unavailableDays?: Array<{ dayOfWeek: number; preferenceType: "UNAVAILABLE" | "ADMIN_FREE_REQUIRED"; reason?: string }>;
  availability?: Array<{ timeSlotId: string; preferenceType: "UNAVAILABLE" | "ADMIN_FREE_REQUIRED" | "PREFERRED"; reason?: string }>;
}

export interface TeacherPageMeta {
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ClassSectionListResponse {
  items: Array<{ id: string; standardId: string; displayName: string; active: boolean }>;
}

export interface TeacherWorkloadReconciliation {
  teacherId: string;
  displayName: string;
  teacherCode: string | null;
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

export interface UnassignedRequirement {
  classSectionId: string;
  classDisplayName: string;
  standardName: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  requiredWeeklyPeriods: number;
}

export interface AssignmentCoverageResponse {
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
  unassignedRequirements: UnassignedRequirement[];
  teachers: TeacherWorkloadReconciliation[];
}

export interface VersionedResponse<T> {
  data: T;
  etag: string | null;
}

/* ==================== Phase F2 DTOs ==================== */

export type UnusedSlotPolicy = "REQUIRE_FULL" | "ALLOW_FREE_PERIODS" | "PREFER_END_OF_DAY";
export type SlotType = "TEACHING" | "RECESS" | "LUNCH" | "ASSEMBLY" | "BLOCKED";
export type EmploymentType = "FULL_TIME" | "PART_TIME" | "VISITING";
export type PreferenceType = "UNAVAILABLE" | "PREFERRED" | "ADMIN_FREE_REQUIRED";
export type AvailabilityState = "AVAILABLE" | "UNAVAILABLE" | "PREFERRED" | "ADMIN_FREE_REQUIRED";

export interface UpdateSchoolProfileRequest {
  name?: string;
  address?: string;
  contactEmail?: string;
  contactPhone?: string;
  timezone?: string;
}

export interface SchoolSettingsResponse {
  unusedSlotPolicy: UnusedSlotPolicy;
  breakResetsConsecutive: boolean;
  defaultMaxConsecutivePeriods: number;
  schedulingConfigRevision: number;
  versionLock: number;
}

export interface UpdateSchoolSettingsRequest {
  unusedSlotPolicy: UnusedSlotPolicy;
  breakResetsConsecutive: boolean;
  defaultMaxConsecutivePeriods: number;
}

export interface CreateAcademicTermRequest {
  name: string;
  startDate: string;
  endDate: string;
}

export interface CalendarTimeSlotDto {
  id: string | null;
  sequenceNo: number;
  teachingSequenceNo?: number | null;
  breakGroupNo?: number | null;
  slotType: SlotType;
  label: string;
  startTime: string;
  endTime: string;
}

export interface WorkingDayLayoutDto {
  dayOfWeek: number;
  isWorkingDay: boolean;
  teachingPeriodCount?: number | null;
  slots: CalendarTimeSlotDto[];
}

export interface ReplaceCalendarRequest {
  days: WorkingDayLayoutDto[];
}

export interface CalendarResponse {
  academicYearId: string;
  calendarRevision: number;
  schedulingConfigRevision: number;
  weeklyTeachingCapacity: number;
  days: WorkingDayLayoutDto[];
}

export interface TeacherResponse {
  id: string;
  teacherCode: string | null;
  displayName: string;
  employmentType: EmploymentType;
  isPrincipalProfile: boolean;
  active: boolean;
  availabilityRevision: number;
  versionLock: number;
}

export interface TeacherPageResponse {
  items: TeacherResponse[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface CreateTeacherRequest {
  teacherCode?: string | null;
  displayName: string;
  employmentType: EmploymentType;
}

export interface UpdateTeacherRequest {
  teacherCode?: string | null;
  displayName?: string;
  employmentType?: EmploymentType;
  active?: boolean;
}

export interface TeacherSlotPreferenceDto {
  timeSlotId: string;
  preferenceType: PreferenceType;
  reason?: string | null;
}

export interface DayUnavailabilityDto {
  dayOfWeek: number;
  preferenceType: PreferenceType;
  reason?: string | null;
}

export interface ReplaceTeacherAvailabilityRequest {
  unavailableDays: DayUnavailabilityDto[];
  preferences: TeacherSlotPreferenceDto[];
}

export interface AvailabilityGridSlotDto {
  timeSlotId: string;
  sequenceNo: number;
  teachingSequenceNo: number | null;
  slotType: SlotType;
  label: string;
  startTime: string;
  endTime: string;
  effectiveState: AvailabilityState;
  reason: string | null;
}

export interface AvailabilityGridDayDto {
  dayOfWeek: number;
  workingDay: boolean;
  wholeDayPreference: PreferenceType | null;
  slots: AvailabilityGridSlotDto[];
}

export interface TeacherAvailabilityResponse {
  teacherId: string;
  academicYearId: string;
  calendarRevision: number;
  availabilityRevision: number;
  schedulingConfigRevision: number;
  unavailableDays: DayUnavailabilityDto[];
  preferences: TeacherSlotPreferenceDto[];
  grid: AvailabilityGridDayDto[];
}

export interface DailyBreakdown {
  dayOfWeek: number;
  teachingSlots: number;
  eligibleSlots: number;
  effectiveCap: number;
  reason?: string | null;
}

export interface TeacherWorkloadSummaryResponse {
  teacherId: string;
  displayName: string;
  teacherCode: string | null;
  employmentType: EmploymentType;
  isPrincipalProfile: boolean;
  active: boolean;
  academicYearId: string;
  policyConfigured: boolean;
  teachingEnabled: boolean;
  maxWeeklyPeriods: number;
  maxDailyPeriods: number;
  exactWeeklyTarget: number | null;
  preferredWeeklyTarget: number | null;
  minFreePeriodsPerDay: number | null;
  minFreePeriodsPerWeek: number | null;
  maxConsecutivePeriods: number | null;
  totalCalendarTeachingPeriods: number;
  eligibleTeachingPeriods: number;
  adminBlockedPeriods: number;
  effectiveWeeklyUpperBound: number;
  assignedWeeklyPeriods: number | null;
  assignmentsStatus: string;
  overloaded: boolean;
  dailyBreakdowns: DailyBreakdown[];
  diagnostics: CapacityDiagnostic[];
}
