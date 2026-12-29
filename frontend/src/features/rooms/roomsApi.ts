import { http } from "../../lib/api/client";

export type RoomCategory =
  | "REGULAR_CLASSROOM"
  | "COMPUTER_LAB"
  | "SCIENCE_LAB"
  | "LIBRARY"
  | "AUDITORIUM"
  | "SPORTS_GROUND"
  | "ART_MUSIC_ROOM"
  | "CUSTOM";

export type RoomAvailabilityType = "UNAVAILABLE" | "PREFERRED";

export interface RoomSettings {
  schoolId: string;
  roomSchedulingEnabled: boolean;
  homeRoomBonusWeight: number;
  minimizeRoomChangesWeight: number;
  minimizeBuildingChangesWeight: number;
  preferredSubjectRoomWeight: number;
  avoidUnnecessaryLabWeight: number;
  versionLock: number;
  updatedAt: string;
}

export interface RoomRecord {
  id: string;
  schoolId: string;
  roomCode: string;
  displayName: string;
  category: RoomCategory;
  customCategoryLabel: string | null;
  building: string;
  floorLabel: string;
  capacity: number;
  equipmentTags: string[];
  active: boolean;
  notes: string | null;
  versionLock: number;
}

export interface RoomAvailabilityOverride {
  id?: string;
  roomId: string;
  timeSlotId: string;
  availabilityType: RoomAvailabilityType;
  reason?: string | null;
}

export interface ClassRoomPolicy {
  classSectionId: string;
  studentStrength: number | null;
  homeRoomId: string | null;
  permittedRoomIds: string[];
  versionLock: number;
}

export interface SubjectRoomRequirement {
  id: string;
  subjectId: string;
  standardId: string | null;
  classSectionId: string | null;
  requiredCategory: RoomCategory | null;
  requiredEquipment: string[];
  mandatoryRoomId: string | null;
  preferredRoomId: string | null;
  roomFree: boolean;
  shareAcrossStandards: boolean;
  versionLock: number;
}

export interface RoomReadinessIssue {
  severity: string;
  code: string;
  message: string;
  entityId: string | null;
}

export const ROOM_CATEGORY_LABELS: Record<RoomCategory, string> = {
  REGULAR_CLASSROOM: "Regular classroom",
  COMPUTER_LAB: "Computer lab",
  SCIENCE_LAB: "Science lab",
  LIBRARY: "Library",
  AUDITORIUM: "Auditorium",
  SPORTS_GROUND: "Sports ground",
  ART_MUSIC_ROOM: "Art & music room",
  CUSTOM: "Custom",
};

export const roomsApi = {
  async getSettings(signal?: AbortSignal): Promise<RoomSettings> {
    return (await http.get<RoomSettings>("/api/v1/rooms/settings", { signal })).data;
  },
  async updateSettings(body: Omit<RoomSettings, "schoolId" | "updatedAt" | "versionLock"> & { expectedVersion?: number }): Promise<RoomSettings> {
    return (await http.put<RoomSettings>("/api/v1/rooms/settings", body)).data;
  },
  async listRooms(params?: { activeOnly?: boolean; category?: RoomCategory; search?: string }, signal?: AbortSignal): Promise<RoomRecord[]> {
    return (await http.get<RoomRecord[]>("/api/v1/rooms", { params, signal })).data;
  },
  async createRoom(body: {
    roomCode: string;
    displayName: string;
    category: RoomCategory;
    customCategoryLabel?: string;
    building?: string;
    floorLabel?: string;
    capacity: number;
    equipmentTags?: string[];
    notes?: string;
  }): Promise<RoomRecord> {
    return (await http.post<RoomRecord>("/api/v1/rooms", body)).data;
  },
  async bulkCreateRooms(items: Array<{
    roomCode: string;
    displayName: string;
    category: RoomCategory;
    building?: string;
    floorLabel?: string;
    capacity: number;
    equipmentTags?: string[];
  }>): Promise<RoomRecord[]> {
    return (await http.post<RoomRecord[]>("/api/v1/rooms/bulk", items)).data;
  },
  async updateRoom(roomId: string, body: {
    expectedVersion: number;
    roomCode: string;
    displayName: string;
    category: RoomCategory;
    customCategoryLabel?: string | null;
    building: string;
    floorLabel: string;
    capacity: number;
    equipmentTags: string[];
    active: boolean;
    notes?: string | null;
  }): Promise<RoomRecord> {
    return (await http.put<RoomRecord>(`/api/v1/rooms/${roomId}`, body)).data;
  },
  async listClassPolicies(academicYearId: string, signal?: AbortSignal): Promise<ClassRoomPolicy[]> {
    return (await http.get<ClassRoomPolicy[]>("/api/v1/rooms/class-policies", { params: { academicYearId }, signal })).data;
  },
  async upsertClassPolicy(
    academicYearId: string,
    classSectionId: string,
    body: { studentStrength: number | null; homeRoomId: string | null; permittedRoomIds: string[] }
  ): Promise<ClassRoomPolicy> {
    return (await http.put<ClassRoomPolicy>(`/api/v1/rooms/class-policies/${classSectionId}`, body, { params: { academicYearId } })).data;
  },
  async listSubjectRequirements(academicYearId: string, signal?: AbortSignal): Promise<SubjectRoomRequirement[]> {
    return (await http.get<SubjectRoomRequirement[]>("/api/v1/rooms/subject-requirements", { params: { academicYearId }, signal })).data;
  },
  async createSubjectRequirement(body: {
    academicYearId: string;
    subjectId: string;
    standardId?: string | null;
    classSectionId?: string | null;
    requiredCategory?: RoomCategory | null;
    requiredEquipment?: string[];
    mandatoryRoomId?: string | null;
    preferredRoomId?: string | null;
    roomFree: boolean;
    shareAcrossStandards: boolean;
  }): Promise<SubjectRoomRequirement> {
    return (await http.post<SubjectRoomRequirement>("/api/v1/rooms/subject-requirements", body)).data;
  },
  async deleteSubjectRequirement(id: string): Promise<void> {
    await http.delete(`/api/v1/rooms/subject-requirements/${id}`);
  },
  async getAvailableRooms(versionId: string, slotId: string, signal?: AbortSignal): Promise<AvailableRoomView[]> {
    return (await http.get<AvailableRoomView[]>(`/api/v1/rooms/timetables/${versionId}/available-rooms`, {
      params: { slotId },
      signal,
    })).data;
  },
  async listAvailability(roomId: string, academicYearId: string, signal?: AbortSignal): Promise<RoomAvailabilityOverride[]> {
    return (await http.get<RoomAvailabilityOverride[]>(`/api/v1/rooms/${roomId}/availability`, {
      params: { academicYearId },
      signal,
    })).data;
  },
  async saveAvailability(
    roomId: string,
    academicYearId: string,
    entries: RoomAvailabilityOverride[]
  ): Promise<RoomAvailabilityOverride[]> {
    return (await http.put<RoomAvailabilityOverride[]>(`/api/v1/rooms/${roomId}/availability`, entries, {
      params: { academicYearId },
    })).data;
  },
  async getReadiness(academicYearId: string, signal?: AbortSignal): Promise<RoomReadinessIssue[]> {
    return (await http.get<RoomReadinessIssue[]>("/api/v1/rooms/readiness", { params: { academicYearId }, signal })).data;
  },
  async getRoomTimetable(versionId: string, roomId?: string, signal?: AbortSignal): Promise<RoomTimetableView> {
    return (await http.get<RoomTimetableView>(`/api/v1/rooms/timetables/${versionId}`, {
      params: roomId ? { roomId } : undefined,
      signal,
    })).data;
  },
  exportRoomXlsx: async (versionId: string) => {
    const res = await http.get<Blob>(`/api/v1/rooms/timetables/${versionId}/export/xlsx`, { responseType: "blob" });
    triggerDownload(res.data, "rooms-timetable.xlsx");
  },
  exportRoomPdf: async (versionId: string) => {
    const res = await http.get<Blob>(`/api/v1/rooms/timetables/${versionId}/export/pdf`, { responseType: "blob" });
    triggerDownload(res.data, "rooms-timetable.pdf");
  },
  downloadRoomTemplate: async (sample: boolean) => {
    const res = await http.get<Blob>("/api/v1/rooms/import/template", {
      params: { sample },
      responseType: "blob",
    });
    triggerDownload(res.data, sample ? "room-template-fixture-a-sample.xlsx" : "room-template-blank.xlsx");
  },
  async importRoomWorkbook(academicYearId: string, file: File, enableRoomScheduling: boolean): Promise<RoomImportResult> {
    const fd = new FormData();
    fd.append("file", file);
    const res = await http.post<RoomImportResult>("/api/v1/rooms/import", fd, {
      params: { academicYearId, enableRoomScheduling },
      headers: { "Content-Type": "multipart/form-data" },
      validateStatus: (s) => (s >= 200 && s < 300) || s === 422,
    });
    return res.data;
  },
};

export interface RoomImportIssue {
  sheet: string;
  row: number;
  column: string;
  rejectedValue: string;
  code: string;
  message: string;
}

export interface RoomImportResult {
  committed: boolean;
  roomsCreated: number;
  availabilityUpdated: number;
  classPoliciesUpdated: number;
  subjectRequirementsCreated: number;
  roomSchedulingEnabled: boolean;
  issues: RoomImportIssue[];
}

export interface RoomUtilizationRow {
  roomId: string;
  roomCode: string;
  displayName: string;
  category: RoomCategory;
  building: string;
  capacity: number;
  occupiedPeriods: number;
  availablePeriods: number;
  utilizationPercent: number;
}

export interface RoomScheduleCell {
  roomCode: string;
  roomName: string;
  dayLabel: string;
  dayOfWeek: number;
  slotLabel: string;
  sequenceNo: number;
  classLabel: string;
  subjectCode: string;
  teacherName: string;
}

export interface AvailableRoomView {
  roomId: string;
  roomCode: string;
  displayName: string;
  category: RoomCategory;
  building: string;
  floorLabel: string;
  capacity: number;
  equipmentTags: string[];
}

export interface RoomTimetableView {
  versionId: string;
  versionName: string;
  status: string;
  roomSchedulingEnabled: boolean;
  utilization: RoomUtilizationRow[];
  cells: RoomScheduleCell[];
}

function triggerDownload(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}
