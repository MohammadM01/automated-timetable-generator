import { describe, expect, it } from "vitest";
import {
  buildLessonBlocks,
  computeSinglePeriods,
  formatCategoryLabel,
  humanizeCode,
  parseCustomDivisionLabels,
} from "./helpers";

describe("schoolConfig helpers", () => {
  it("computes single periods from weekly periods and double blocks", () => {
    expect(computeSinglePeriods(6, 0)).toBe(6);
    expect(computeSinglePeriods(6, 1)).toBe(4);
    expect(computeSinglePeriods(5, 2)).toBe(1);
    expect(computeSinglePeriods(4, 2)).toBe(0);
    expect(computeSinglePeriods(0, 0)).toBe(0);
  });

  it("builds valid lesson block decompositions and rejects excess doubles", () => {
    expect(buildLessonBlocks(6, 1)).toEqual({
      valid: true,
      error: null,
      singlePeriods: 4,
      blocks: [
        { durationPeriods: 1, count: 4 },
        { durationPeriods: 2, count: 1 },
      ],
    });
    expect(buildLessonBlocks(4, 2)).toEqual({
      valid: true,
      error: null,
      singlePeriods: 0,
      blocks: [{ durationPeriods: 2, count: 2 }],
    });
    expect(buildLessonBlocks(0, 0)).toEqual({
      valid: true,
      error: null,
      singlePeriods: 0,
      blocks: [],
    });
    const invalid = buildLessonBlocks(3, 2);
    expect(invalid.valid).toBe(false);
    expect(invalid.error).toContain("exceeding");
  });

  it("parses and deduplicates custom division labels case-insensitively", () => {
    expect(parseCustomDivisionLabels(" G1, G2;\ng1\nB1 , , b2 ")).toEqual(["G1", "G2", "B1", "b2"]);
    expect(parseCustomDivisionLabels("   ")).toEqual([]);
  });

  it("formats categories and humanizes backend issue codes", () => {
    expect(formatCategoryLabel("CO_CURRICULAR")).toBe("Co-curricular");
    expect(humanizeCode("TEACHER_INELIGIBLE")).toBe("Teacher Ineligible");
  });
});
