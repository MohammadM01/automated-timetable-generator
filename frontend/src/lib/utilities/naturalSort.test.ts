import { describe, expect, it } from "vitest";
import {
  compareAcademicNatural,
  formatStandardLabel,
  formatSubjectLabel,
} from "./naturalSort";

describe("naturalSort", () => {
  it("orders Roman numeral standards V..X naturally", () => {
    const input = ["IX", "V", "X", "VII", "VI", "VIII"];
    expect(input.sort(compareAcademicNatural)).toEqual(["V", "VI", "VII", "VIII", "IX", "X"]);
  });

  it("orders class divisions G1, G2, G3, G10 naturally", () => {
    const input = ["V G10", "V G2", "IX G1", "V G1", "VI G3", "V G3"];
    expect(input.sort(compareAcademicNatural)).toEqual([
      "V G1",
      "V G2",
      "V G3",
      "V G10",
      "VI G3",
      "IX G1",
    ]);
  });

  it("orders teacher codes T1, T2, T3, T10 naturally", () => {
    const input = ["T10", "T2", "T1", "T11", "T3"];
    expect(input.sort(compareAcademicNatural)).toEqual(["T1", "T2", "T3", "T10", "T11"]);
  });

  it("avoids redundant V (V) labels", () => {
    expect(formatStandardLabel("V", "V")).toBe("V");
    expect(formatStandardLabel("Grade 5", "V")).toBe("Grade 5 (V)");
    expect(formatSubjectLabel("Mathematics", "MATH")).toBe("Mathematics");
    expect(formatSubjectLabel("MATH", "MATH")).toBe("MATH");
  });
});
