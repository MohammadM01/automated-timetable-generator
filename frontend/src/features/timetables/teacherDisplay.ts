import { useEffect, useState } from "react";

export type TeacherDisplayMode = "FULL_NAMES" | "CODES" | "FULL_NAMES_WITH_CODES";

const STORAGE_KEY = "ism-teacher-display-mode";

export function loadTeacherDisplayMode(): TeacherDisplayMode {
  if (typeof window === "undefined") return "FULL_NAMES";
  const raw = window.localStorage.getItem(STORAGE_KEY);
  if (raw === "CODES" || raw === "FULL_NAMES_WITH_CODES" || raw === "FULL_NAMES") {
    return raw;
  }
  return "FULL_NAMES";
}

export function saveTeacherDisplayMode(mode: TeacherDisplayMode): void {
  if (typeof window === "undefined") return;
  window.localStorage.setItem(STORAGE_KEY, mode);
  window.dispatchEvent(new CustomEvent("ism-teacher-display-mode-changed", { detail: mode }));
}

export function useTeacherDisplayMode(): [TeacherDisplayMode, (m: TeacherDisplayMode) => void] {
  const [mode, setModeState] = useState<TeacherDisplayMode>(() => loadTeacherDisplayMode());

  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key === STORAGE_KEY) setModeState(loadTeacherDisplayMode());
    };
    const onCustom = (e: Event) => {
      const next = (e as CustomEvent<TeacherDisplayMode>).detail;
      if (next) setModeState(next);
    };
    window.addEventListener("storage", onStorage);
    window.addEventListener("ism-teacher-display-mode-changed", onCustom);
    return () => {
      window.removeEventListener("storage", onStorage);
      window.removeEventListener("ism-teacher-display-mode-changed", onCustom);
    };
  }, []);

  const setMode = (next: TeacherDisplayMode) => {
    setModeState(next);
    saveTeacherDisplayMode(next);
  };

  return [mode, setMode];
}

/**
 * Formats a teacher name strictly according to the user's display preference.
 * Never truncates, abbreviates, strips surnames, or invents initials.
 */
export function formatTeacherLabel(
  displayName: string | null | undefined,
  teacherCode: string | null | undefined,
  mode: TeacherDisplayMode = "FULL_NAMES"
): string {
  const name = (displayName ?? "").trim();
  const code = (teacherCode ?? "").trim();
  if (mode === "CODES") return code || name || "Unknown Teacher";
  if (mode === "FULL_NAMES_WITH_CODES") {
    if (name && code) return `${name} (${code})`;
    return name || code || "Unknown Teacher";
  }
  return name || code || "Unknown Teacher";
}
