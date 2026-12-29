import { useEffect, useMemo, useState } from "react";
import { AlertTriangle, CheckCircle2, ChevronDown, ChevronUp, Columns3, RefreshCw, Search } from "lucide-react";
import { Badge } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { cn } from "../../lib/utilities/cn";
import type { SheetMappingProposal } from "./importApi";

interface ColumnMappingPanelProps {
  proposals: SheetMappingProposal[];
  busy: boolean;
  forceOpen?: boolean;
  onApply: (overrides: Record<string, Record<string, string>>) => void;
}

export function ColumnMappingPanel({ proposals, busy, forceOpen = false, onApply }: ColumnMappingPanelProps) {
  const needsAny = proposals.some((p) => p.needsConfirmation);
  const [open, setOpen] = useState(forceOpen || needsAny);
  const [activeSheet, setActiveSheet] = useState<string>(() => {
    const firstNeeds = proposals.find((p) => p.needsConfirmation);
    return (firstNeeds ?? proposals[0])?.sheetType ?? "";
  });
  const [search, setSearch] = useState("");
  const [draft, setDraft] = useState<Record<string, Record<string, string>>>(() => {
    const init: Record<string, Record<string, string>> = {};
    for (const p of proposals) {
      init[p.sheetType] = { ...p.mappedFields };
    }
    return init;
  });

  // Sync draft when proposals change from server (preserve valid selections)
  const proposalKey = proposals.map((p) => `${p.sheetType}:${p.sourceHeaders.join(",")}:${Object.keys(p.mappedFields).join(",")}:${p.needsConfirmation}`).join("|");
  useEffect(() => {
    const next: Record<string, Record<string, string>> = {};
    for (const p of proposals) {
      next[p.sheetType] = { ...p.mappedFields };
    }
    setDraft(next);
    if (proposals.some((p) => p.needsConfirmation)) setOpen(true);
    if (!proposals.some((p) => p.sheetType === activeSheet) && proposals.length > 0) {
      setActiveSheet((proposals.find((p) => p.needsConfirmation) ?? proposals[0]).sheetType);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [proposalKey]);

  const currentProposal = proposals.find((p) => p.sheetType === activeSheet) ?? proposals[0];

  const validation = useMemo(() => {
    const dupesBySheet: Record<string, string[]> = {};
    const missingBySheet: Record<string, string[]> = {};
    let hasError = false;
    for (const p of proposals) {
      const sheetDraft = draft[p.sheetType] ?? {};
      const seen = new Map<string, string>();
      const dupes: string[] = [];
      for (const [fieldKey, hdr] of Object.entries(sheetDraft)) {
        if (!hdr) continue;
        if (seen.has(hdr)) {
          dupes.push(`${hdr} (${seen.get(hdr)}, ${fieldKey})`);
          hasError = true;
        } else {
          seen.set(hdr, fieldKey);
        }
      }
      const missing: string[] = [];
      for (const spec of p.fieldSpecs ?? []) {
        if (spec.required && !sheetDraft[spec.fieldKey]) {
          missing.push(spec.header.replace("*", ""));
          hasError = true;
        }
      }
      if (dupes.length > 0) dupesBySheet[p.sheetType] = dupes;
      if (missing.length > 0) missingBySheet[p.sheetType] = missing;
    }
    return { dupesBySheet, missingBySheet, hasError };
  }, [proposals, draft]);

  if (proposals.length === 0) return null;

  const currentDraft = currentProposal ? draft[currentProposal.sheetType] ?? {} : {};
  const specs = (currentProposal?.fieldSpecs ?? []).filter((sp) => {
    if (!search.trim()) return true;
    const q = search.trim().toLowerCase();
    return (
      sp.header.toLowerCase().includes(q) ||
      sp.fieldKey.toLowerCase().includes(q) ||
      sp.description.toLowerCase().includes(q)
    );
  });

  const usedHeaders = new Set(Object.values(currentDraft).filter(Boolean));
  const ignoredHeaders = (currentProposal?.sourceHeaders ?? []).filter((h) => h && !usedHeaders.has(h));

  return (
    <div
      className={cn(
        "rounded-xl border",
        needsAny
          ? "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)]/50"
          : "border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/30"
    )}
    >
      <button
        type="button"
        onClick={() => setOpen((o) => !o)}
        className="flex w-full items-center justify-between gap-3 px-4 py-3 text-left"
      >
        <div className="flex flex-wrap items-center gap-2">
          <Columns3 className="h-4 w-4 text-[var(--ism-primary-text)]" />
          <span className="text-[13.5px] font-semibold text-[var(--ism-text)]">
            Column mapping ({proposals.length} sheet{proposals.length === 1 ? "" : "s"})
          </span>
          {needsAny ? (
            <Badge tone="warning">Confirmation required</Badge>
          ) : (
            <Badge tone="success">All required columns mapped</Badge>
          )}
        </div>
        {open ? <ChevronUp className="h-4 w-4 text-[var(--ism-text-muted)]" /> : <ChevronDown className="h-4 w-4 text-[var(--ism-text-muted)]" />}
      </button>

      {open && currentProposal && (
        <div className="border-t border-[var(--ism-border)] p-4 space-y-4 bg-[var(--ism-surface)] rounded-b-xl">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap gap-1.5">
              {proposals.map((p) => {
                const hasIssue = p.needsConfirmation || Boolean(validation.dupesBySheet[p.sheetType]) || Boolean(validation.missingBySheet[p.sheetType]);
                return (
                  <button
                    key={p.sheetType}
                    type="button"
                    onClick={() => setActiveSheet(p.sheetType)}
                    className={cn(
                      "rounded-lg border px-2.5 py-1.5 text-[12px] font-medium transition-colors flex items-center gap-1.5",
                      p.sheetType === currentProposal.sheetType
                        ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                        : "border-[var(--ism-border)] text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)]"
                    )}
                  >
                    {p.sourceSheetName}
                    {hasIssue ? (
                      <AlertTriangle className="h-3 w-3 text-[var(--ism-warning)]" />
                    ) : (
                      <CheckCircle2 className="h-3 w-3 text-[var(--ism-success)]" />
                    )}
                  </button>
                );
              })}
            </div>

            <div className="relative w-full sm:w-56">
              <Search className="pointer-events-none absolute left-2.5 top-2 h-3.5 w-3.5 text-[var(--ism-text-muted)]" />
              <input
                type="text"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Filter target fields..."
                className="h-8 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] pl-8 pr-2 text-[12px] text-[var(--ism-text)]"
              />
            </div>
          </div>

          {(validation.dupesBySheet[currentProposal.sheetType] || validation.missingBySheet[currentProposal.sheetType]) && (
            <div className="rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-2.5 text-[12px] text-[var(--ism-danger)] space-y-0.5">
              {validation.missingBySheet[currentProposal.sheetType] && (
                <p><strong>Required fields missing:</strong> {validation.missingBySheet[currentProposal.sheetType].join(", ")}</p>
              )}
              {validation.dupesBySheet[currentProposal.sheetType] && (
                <p><strong>Duplicate column mappings:</strong> {validation.dupesBySheet[currentProposal.sheetType].join("; ")}</p>
              )}
            </div>
          )}

          <div className="overflow-x-auto rounded-lg border border-[var(--ism-border)]">
            <table className="w-full text-left text-[12.5px]">
              <thead className="bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                <tr>
                  <th className="px-3 py-2">Target field</th>
                  <th className="px-3 py-2">Spreadsheet column</th>
                  <th className="px-3 py-2">Sample values</th>
                  <th className="px-3 py-2">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {specs.map((spec) => {
                  const chosen = currentDraft[spec.fieldKey] ?? "";
                  const candidates = currentProposal.ambiguousCandidates?.[spec.fieldKey] ?? [];
                  const samples = chosen ? currentProposal.sampleValuesByHeader?.[chosen] ?? [] : [];
                  const isMissing = spec.required && !chosen;
                  const isDupe = Boolean(chosen) && Object.entries(currentDraft).filter(([, v]) => v === chosen).length > 1;
                  return (
                    <tr key={spec.fieldKey} className={isMissing || isDupe ? "bg-[var(--ism-danger-bg)]/30" : ""}>
                      <td className="px-3 py-2.5 align-top">
                        <div className="flex items-center gap-1.5 font-medium text-[var(--ism-text)]">
                          {spec.header.replace("*", "")}
                          {spec.required ? (
                            <Badge tone="brand" className="text-[10px]">Required</Badge>
                          ) : (
                            <Badge tone="neutral" className="text-[10px]">Optional</Badge>
                          )}
                        </div>
                        <p className="mt-0.5 text-[11px] text-[var(--ism-text-muted)]">{spec.description}</p>
                        {candidates.length > 0 && !chosen && (
                          <p className="mt-1 text-[11px] font-medium text-[var(--ism-warning)]">
                            Ambiguous matches: {candidates.join(" or ")}
                          </p>
                        )}
                      </td>
                      <td className="px-3 py-2.5 align-top">
                        <select
                          aria-label={`Map ${spec.header.replace("*", "")} on ${currentProposal.sourceSheetName}`}
                          value={chosen}
                          onChange={(e) => {
                            const val = e.target.value;
                            setDraft((prev) => ({
                              ...prev,
                              [currentProposal.sheetType]: {
                                ...(prev[currentProposal.sheetType] ?? {}),
                                [spec.fieldKey]: val,
                              },
                            }));
                          }}
                          className={cn(
                            "h-8 w-full min-w-[180px] rounded-lg border bg-[var(--ism-surface)] px-2 text-[12px]",
                            isMissing || isDupe
                              ? "border-[var(--ism-danger)]"
                              : "border-[var(--ism-border)]"
                          )}
                        >
                          <option value="">
                            {spec.required ? "Select spreadsheet column…" : "Ignore (optional)"}
                          </option>
                          {currentProposal.sourceHeaders.filter(Boolean).map((hdr) => (
                            <option key={hdr} value={hdr}>
                              {hdr}{candidates.includes(hdr) ? " (match)" : ""}
                            </option>
                          ))}
                        </select>
                      </td>
                      <td className="px-3 py-2.5 align-top text-[11.5px] font-mono text-[var(--ism-text-secondary)]">
                        {samples.length > 0 ? samples.join(" · ") : "—"}
                      </td>
                      <td className="px-3 py-2.5 align-top">
                        {isDupe ? (
                          <Badge tone="danger">Duplicate</Badge>
                        ) : isMissing ? (
                          <Badge tone="danger">Required</Badge>
                        ) : !chosen ? (
                          <Badge tone="neutral">Ignored</Badge>
                        ) : currentProposal.mappedFields[spec.fieldKey] === chosen ? (
                          <Badge tone="success">Mapped</Badge>
                        ) : (
                          <Badge tone="brand">Updated</Badge>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          {ignoredHeaders.length > 0 && (
            <p className="text-[11.5px] text-[var(--ism-text-muted)]">
              <strong>Ignored spreadsheet columns on {currentProposal.sourceSheetName}:</strong> {ignoredHeaders.join(", ")}
            </p>
          )}

          <div className="flex flex-wrap items-center justify-between gap-2">
            <p className="text-[11.5px] text-[var(--ism-text-muted)]">
              Applying updates revalidates every sheet against your school&apos;s current settings without saving data yet.
            </p>
            <Button
              size="sm"
              loading={busy}
              disabled={busy || validation.hasError}
              onClick={() => onApply(draft)}
            >
              <RefreshCw className="h-3.5 w-3.5" /> Apply mapping &amp; revalidate
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}
