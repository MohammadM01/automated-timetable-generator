import sampleData from "./data/sample.json";
import type {
  QualityMetricRow,
  TimetableCellData,
  TimetableDayColumn,
  TimetableDisplayModel,
  TimetableRow,
} from "../timetables/types";

export const DEMO_DAYS: TimetableDayColumn[] = [
  { dayId: "d1", label: "Monday", shortLabel: "Mon" },
  { dayId: "d2", label: "Tuesday", shortLabel: "Tue" },
  { dayId: "d3", label: "Wednesday", shortLabel: "Wed" },
  { dayId: "d4", label: "Thursday", shortLabel: "Thu" },
  { dayId: "d5", label: "Friday", shortLabel: "Fri" },
  { dayId: "d6", label: "Saturday", shortLabel: "Sat" },
];

export const DEMO_ENTITIES = [
  { id: 0, label: "V G1", group: "class" as const, hasInitial: true },
  { id: 1, label: "IX G1", group: "class" as const, hasInitial: true },
  { id: 2, label: "Teacher T1", group: "teacher" as const, hasInitial: true },
  { id: 3, label: "Principal", group: "teacher" as const, hasInitial: false },
];

const SUBJECT_NAMES: Record<string, string> = {
  ENG: "English",
  HIN: "Hindi",
  MATH: "Mathematics",
  SCI: "Science",
  PE: "Physical Ed.",
  MAR: "Marathi",
  GEOG: "Geography",
  ART: "Art",
  COMP: "Computer",
  MUS: "Music",
  HIST: "History",
  LIB: "Library",
  LAB: "Lab",
};

const SUBJECT_COLORS: Record<string, string> = {
  ENG: "#5263d8",
  MATH: "#7950cd",
  SCI: "#0d8a72",
  HIN: "#c26413",
  MAR: "#be4475",
  HIST: "#a85636",
  COMP: "#127caa",
  GEOG: "#498133",
  PE: "#008598",
  LAB: "#0d8a72",
  LIB: "#5b6982",
  ART: "#bc467b",
  MUS: "#8354c7",
};

export const DEMO_QUALITY_METRICS: QualityMetricRow[] = [
  { id: "CON-S02", label: "Teacher internal gaps", initialRaw: 597, finalRaw: 390, weight: 15 },
  { id: "CON-S03", label: "Subject distribution", initialRaw: 313, finalRaw: 178, weight: 10 },
  { id: "CON-S09", label: "Adjacent single repeats", initialRaw: 73, finalRaw: 12, weight: 12 },
  { id: "CON-S01", label: "Daily workload spread", initialRaw: 156, finalRaw: 132, weight: 10 },
  { id: "CON-S07", label: "Free period spread", initialRaw: 161, finalRaw: 140, weight: 5 },
];

const PERIOD_TIMES = [
  "08:15–08:55",
  "08:55–09:35",
  "09:35–10:15",
  "10:30–11:10",
  "11:10–11:50",
  "11:50–12:30",
  "12:30–13:10",
  "13:10–13:50",
  "13:50–14:30",
];

const DEMO_ROWS: TimetableRow[] = [
  { kind: "period", rowId: "p1", label: "P1", timeRange: PERIOD_TIMES[0] },
  { kind: "period", rowId: "p2", label: "P2", timeRange: PERIOD_TIMES[1] },
  { kind: "period", rowId: "p3", label: "P3", timeRange: PERIOD_TIMES[2] },
  { kind: "separator", rowId: "recess", label: "Short Recess", timeRange: "10:15–10:30" },
  { kind: "period", rowId: "p4", label: "P4", timeRange: PERIOD_TIMES[3] },
  { kind: "period", rowId: "p5", label: "P5", timeRange: PERIOD_TIMES[4] },
  { kind: "period", rowId: "p6", label: "P6", timeRange: PERIOD_TIMES[5] },
  { kind: "period", rowId: "p7", label: "P7", timeRange: PERIOD_TIMES[6] },
  { kind: "period", rowId: "p8", label: "P8", timeRange: PERIOD_TIMES[7] },
  { kind: "period", rowId: "p9", label: "P9", timeRange: PERIOD_TIMES[8] },
];

function parseRawCell(raw: string) {
  const base = raw.split("[")[0];
  const parts = base.split(/[:()]/).filter(Boolean);
  const isTeacherFormat = raw.includes(":");
  const code = isTeacherFormat ? parts[1] : parts[0];
  const who = isTeacherFormat ? parts[0] : parts[1] ?? "";
  return {
    code,
    who,
    subjectName: SUBJECT_NAMES[code] ?? code,
    locked: raw.includes("[LOCK]"),
    isDouble: raw.includes("[DBL]"),
  };
}

export function buildDemoTimetable(entityId: number, stage: 0 | 1): TimetableDisplayModel {
  const entity = DEMO_ENTITIES[entityId] ?? DEMO_ENTITIES[0];
  const effectiveStage: 0 | 1 = entity.hasInitial ? stage : 1;
  const datasetIdx = entityId === 3 ? 6 : entityId * 2 + effectiveStage;
  const grid = (sampleData as string[][][])[datasetIdx];

  const weeklyCounts: Record<string, number> = {};
  for (const dayArr of grid) {
    for (const raw of dayArr) {
      if (raw === "N/A" || raw === "FREE") continue;
      const { code } = parseRawCell(raw);
      weeklyCounts[code] = (weeklyCounts[code] ?? 0) + 1;
    }
  }

  const cells: Record<string, TimetableCellData> = {};
  const legendMap = new Map<string, { code: string; label: string; color: string }>();
  let teachingPeriodCount = 0;

  DEMO_DAYS.forEach((day, dIdx) => {
    const dayArr = grid[dIdx];
    for (let p = 0; p < 9; p++) {
      const rowId = `p${p + 1}`;
      const raw = dayArr[p];
      if (raw === "N/A") {
        cells[`${day.dayId}:${rowId}`] = { kind: "nonexistent" };
      } else if (raw === "FREE") {
        cells[`${day.dayId}:${rowId}`] = { kind: "free" };
      } else {
        teachingPeriodCount++;
        const parsed = parseRawCell(raw);
        const color = SUBJECT_COLORS[parsed.code] ?? "#5243cf";
        const secondaryLabel =
          entity.group === "class"
            ? parsed.who ? `Teacher ${parsed.who}` : ""
            : parsed.who ? `Class ${parsed.who}` : "";

        cells[`${day.dayId}:${rowId}`] = {
          kind: "lesson",
          subjectCode: parsed.code,
          subjectName: parsed.subjectName,
          secondaryLabel,
          color,
          locked: parsed.locked,
          isDouble: parsed.isDouble,
          weeklyCount: weeklyCounts[parsed.code],
          notes: "Static synthetic output from the local Phase 15.2 Run C demonstration (60s two-stage CP-SAT run).",
        };
        if (!legendMap.has(parsed.code)) {
          legendMap.set(parsed.code, { code: parsed.code, label: parsed.subjectName, color });
        }
      }
    }
  });

  return {
    id: `demo-${entityId}-${effectiveStage}`,
    title: entity.group === "class" ? `Class ${entity.label}` : entity.label,
    subtitle: effectiveStage === 1 ? "Optimized (60s synthetic run)" : "Initial feasible schedule",
    days: DEMO_DAYS,
    rows: DEMO_ROWS,
    cells,
    teachingPeriodCount,
    legend: Array.from(legendMap.values()),
  };
}

/**
 * Lazily imports write-excel-file strictly when the user clicks "Export sample Excel" in the public demo.
 * Write-only, MIT-licensed, zero parsing CVEs, and completely excluded from initial bundles.
 */
export async function exportDemoWorkbook(stage: 0 | 1): Promise<void> {
  const { default: writeXlsxFile } = await import("write-excel-file/browser");
  const dayNames = DEMO_DAYS.map((d) => d.label);

  const sheets = DEMO_ENTITIES.filter((entity) => entity.hasInitial || stage === 1).map((entity) => {
    const datasetIdx = entity.id === 3 ? 6 : entity.id * 2 + stage;
    const rows = (sampleData as string[][][])[datasetIdx];
    const headerRow = ["Period", ...dayNames].map((text) => ({
      value: text,
      fontWeight: "bold" as const,
    }));
    const dataRows = rows[0].map((_, p) => [
      { value: `P${p + 1}`, fontWeight: "bold" as const },
      ...rows.map((day) => ({ value: day[p] })),
    ]);
    return {
      sheet: entity.label,
      orientation: "landscape" as const,
      columns: [{ width: 10 }, ...dayNames.map(() => ({ width: 24 }))],
      data: [headerRow, ...dataRows],
    };
  });

  await writeXlsxFile(sheets).toFile(`iSM-demo-${stage ? "optimized" : "initial"}.xlsx`);
}
