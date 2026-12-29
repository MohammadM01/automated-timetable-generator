const ROMAN_MAP: Record<string, number> = {
  I: 1,
  II: 2,
  III: 3,
  IV: 4,
  V: 5,
  VI: 6,
  VII: 7,
  VIII: 8,
  IX: 9,
  X: 10,
  XI: 11,
  XII: 12,
  XIII: 13,
  XIV: 14,
  XV: 15,
};

const NURSERY_ORDER: Record<string, number> = {
  PRE: -4,
  PLAYGROUP: -4,
  NUR: -3,
  NURSERY: -3,
  LKG: -2,
  JKG: -2,
  KG1: -2,
  UKG: -1,
  SKG: -1,
  KG2: -1,
};

function leadingGradeRank(raw: string): number | null {
  const first = raw.trim().toUpperCase().split(/[\s\-_/]+/)[0] ?? "";
  if (first in NURSERY_ORDER) return NURSERY_ORDER[first];
  if (first in ROMAN_MAP) return ROMAN_MAP[first];
  if (/^\d+$/.test(first)) return Number(first);
  return null;
}

/**
 * Natural academic comparator supporting Roman numerals (V..X),
 * alphanumeric suffixes (G1..G10, T1..T10), and optional configured sort order.
 */
export function compareAcademicNatural(a: string, b: string): number {
  const sa = (a ?? "").trim();
  const sb = (b ?? "").trim();
  if (sa === sb) return 0;

  const ra = leadingGradeRank(sa);
  const rb = leadingGradeRank(sb);
  if (ra !== null && rb !== null && ra !== rb) {
    return ra - rb;
  }

  return sa.localeCompare(sb, undefined, { numeric: true, sensitivity: "base" });
}

export function compareByOrderThenNatural<T>(
  a: T,
  b: T,
  getOrder: (item: T) => number | null | undefined,
  getLabel: (item: T) => string
): number {
  const oa = getOrder(a);
  const ob = getOrder(b);
  if (typeof oa === "number" && typeof ob === "number" && oa !== ob) {
    return oa - ob;
  }
  return compareAcademicNatural(getLabel(a), getLabel(b));
}

export function formatStandardLabel(name: string, code?: string | null): string {
  const n = (name ?? "").trim();
  const c = (code ?? "").trim();
  if (!c || n.toLowerCase() === c.toLowerCase()) return n || c;
  return `${n} (${c})`;
}

export function formatSubjectLabel(name: string, code?: string | null): string {
  const n = (name ?? "").trim();
  const c = (code ?? "").trim();
  if (!c || n.toLowerCase() === c.toLowerCase()) return n || c;
  return n;
}

export function shortCodeFrom(code: string | null | undefined, name: string | null | undefined): string {
  const c = (code ?? "").trim();
  if (c) return c;
  return (name ?? "").trim().slice(0, 6).toUpperCase();
}
