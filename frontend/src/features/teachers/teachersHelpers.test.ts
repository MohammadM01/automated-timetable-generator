import { describe, expect, it } from "vitest";
import { findDuplicateDraftCodes } from "./TeacherCreatePage";
import { buildSparseAvailabilityPayload } from "./TeacherDetailPage";

describe("teacher helper logic", () => {
  it("detects duplicate non-empty teacher codes case-insensitively in bulk draft", () => {
    const dups = findDuplicateDraftCodes([
      { teacherCode: "t-01" },
      { teacherCode: " T-01 " },
      { teacherCode: "" },
      { teacherCode: "  " },
      { teacherCode: "T-02" },
    ]);
    expect([...dups]).toEqual(["T-01"]);
  });

  it("builds deterministic sparse availability payload without AVAILABLE rows", () => {
    const payload = buildSparseAvailabilityPayload(
      { 6: { type: "UNAVAILABLE", reason: "  Saturday off  " } },
      {
        "slot-b": { type: "PREFERRED", reason: " " },
        "slot-a": { type: "ADMIN_FREE_REQUIRED", reason: "Parent meeting" },
      }
    );
    expect(payload.unavailableDays).toEqual([
      { dayOfWeek: 6, preferenceType: "UNAVAILABLE", reason: "Saturday off" },
    ]);
    expect(payload.preferences).toEqual([
      { timeSlotId: "slot-a", preferenceType: "ADMIN_FREE_REQUIRED", reason: "Parent meeting" },
      { timeSlotId: "slot-b", preferenceType: "PREFERRED", reason: null },
    ]);
  });
});
