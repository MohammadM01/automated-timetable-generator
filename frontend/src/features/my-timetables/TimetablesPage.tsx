import { useEffect, useMemo, useState } from "react";
import { Link, useNavigate, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  CheckCircle2,
  Copy,
  GitCompare,
  History,
  RotateCcw,
  Sparkles,
  TableProperties,
  Trash2,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { dashboardApi } from "../dashboard/dashboardApi";
import { dataManagementApi } from "../data-management/dataManagementApi";
import {
  timetableApi,
  type TimetableVersionSummary,
  type VersionCompareResponse,
} from "./timetableApi";

function statusTone(status: string): "success" | "brand" | "neutral" {
  if (status === "PUBLISHED") return "success";
  if (status === "DRAFT") return "brand";
  return "neutral";
}

export default function TimetablesPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const toast = useToast();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => dashboardApi.listAcademicYears(signal),
    enabled: Boolean(schoolId),
  });

  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
      setSelectedYearId((yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0]).id);
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const [tab, setTab] = useState<"all" | "drafts" | "history">("all");
  const [actionError, setActionError] = useState<ApiClientError | null>(null);
  const [cloneTarget, setCloneTarget] = useState<{ item: TimetableVersionSummary; mode: "duplicate" | "restore" } | null>(null);
  const [cloneName, setCloneName] = useState("");
  const [compareLeft, setCompareLeft] = useState("");
  const [compareRight, setCompareRight] = useState("");
  const [compareResult, setCompareResult] = useState<VersionCompareResponse | null>(null);

  const versionsQuery = useQuery({
    queryKey: ["school", schoolId, "timetables", selectedYearId],
    queryFn: ({ signal }) => timetableApi.listVersions({ academicYearId: selectedYearId ?? undefined }, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const allVersions = useMemo(() => versionsQuery.data?.items ?? [], [versionsQuery.data]);
  const published = allVersions.find((v) => v.status === "PUBLISHED") ?? null;
  const visible = useMemo(() => {
    if (tab === "drafts") return allVersions.filter((v) => v.status === "DRAFT");
    if (tab === "history") return allVersions.filter((v) => v.status !== "DRAFT");
    return allVersions;
  }, [allVersions, tab]);

  const cloneMut = useMutation({
    mutationFn: () => {
      if (!cloneTarget) throw new Error("Missing source version.");
      return cloneTarget.mode === "restore"
        ? timetableApi.restoreAsDraft(cloneTarget.item.id, cloneName.trim())
        : timetableApi.duplicate(cloneTarget.item.id, cloneName.trim());
    },
    onSuccess: (res) => {
      setActionError(null);
      setCloneTarget(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetables"] });
      toast.notify({ title: `Created draft "${res.data.version.name}"`, tone: "success" });
      navigate(`/app/timetables/${res.data.version.id}`);
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const compareMut = useMutation({
    mutationFn: () => timetableApi.compareVersions(compareLeft, compareRight),
    onSuccess: (res) => {
      setActionError(null);
      setCompareResult(res);
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const deleteDraftMut = useMutation({
    mutationFn: (versionId: string) => dataManagementApi.deleteTimetableDraft(versionId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetables"] });
      toast.notify({ title: "Draft deleted permanently", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<TableProperties className="h-5 w-5" />}
        title="Create an academic year first"
        description="Drafts and published timetables belong to an academic year."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            My timetables
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Edit drafts with live conflict checking, undo/redo history, compare versions, and publish the official school timetable.
          </p>
        </div>
        <Link to="/app/generate">
          <Button size="sm">
            <Sparkles className="h-4 w-4" /> Generate new alternatives
          </Button>
        </Link>
      </div>

      {actionError && (
        <ErrorPanel
          title="Timetable action failed"
          message={actionError.message}
          correlationId={actionError.correlationId}
          onRetry={() => {
            setActionError(null);
            void versionsQuery.refetch();
          }}
        />
      )}

      {/* Official Published Banner */}
      {published && (
        <Card className="border-[var(--ism-success-border)] bg-[var(--ism-success-bg)] p-5">
          <div className="flex flex-wrap items-center justify-between gap-4">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <Badge tone="success"><CheckCircle2 className="h-3 w-3" /> Official published</Badge>
                <span className="text-[15px] font-semibold text-[var(--ism-text)]">
                  v{published.versionNumber} · {published.name}
                </span>
                {published.stale && <Badge tone="warning">Stale config (r{published.snapshotConfigRevision})</Badge>}
              </div>
              <p className="text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums">
                {formatNumber(published.totalPeriods)} periods · Penalty {published.qualityScore ?? "—"} · Published by{" "}
                {published.publishedByName ?? "Principal"} on{" "}
                {published.publishedAt ? new Date(published.publishedAt).toLocaleString() : "—"}
              </p>
            </div>
            <div className="flex flex-wrap gap-2">
              <Button
                variant="outline"
                size="sm"
                onClick={() => {
                  setCloneTarget({ item: published, mode: "duplicate" });
                  setCloneName(`${published.name} (Copy)`);
                }}
              >
                <Copy className="h-3.5 w-3.5" /> Duplicate as draft
              </Button>
              <Link to={`/app/timetables/${published.id}`}>
                <Button size="sm">Open published</Button>
              </Link>
            </div>
          </div>
        </Card>
      )}

      {/* Tabs + Version List */}
      <Card className="p-5 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex gap-1 rounded-lg bg-[var(--ism-surface-muted)] p-1">
            {[
              { id: "all" as const, label: `All (${allVersions.length})` },
              { id: "drafts" as const, label: `Drafts (${allVersions.filter((v) => v.status === "DRAFT").length})` },
              { id: "history" as const, label: `Published & history (${allVersions.filter((v) => v.status !== "DRAFT").length})` },
            ].map((t) => (
              <button
                key={t.id}
                type="button"
                onClick={() => setTab(t.id)}
                className={cn(
                  "rounded-md px-3 py-1.5 text-[12.5px] font-medium cursor-pointer",
                  tab === t.id
                    ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                    : "text-[var(--ism-text-secondary)]"
                )}
              >
                {t.label}
              </button>
            ))}
          </div>
        </div>

        {versionsQuery.isLoading ? (
          <div className="space-y-2">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-16 w-full" />)}</div>
        ) : visible.length === 0 ? (
          <p className="py-10 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
            No timetables here yet. Open a completed run in{" "}
            <Link to="/app/generate" className="text-[var(--ism-primary-text)] hover:underline">Generate</Link>{" "}
            and click <strong>Create editable draft</strong>.
          </p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[780px] text-left text-[13px]">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[11.5px] font-medium text-[var(--ism-text-muted)]">
                  <th className="py-2.5 pr-4">Version</th>
                  <th className="py-2.5 pr-4">Status</th>
                  <th className="py-2.5 pr-4">Source / Edits</th>
                  <th className="py-2.5 pr-4 text-right">Penalty</th>
                  <th className="py-2.5 pr-4">Config</th>
                  <th className="py-2.5 pr-4">Updated</th>
                  <th className="py-2.5 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {visible.map((v) => (
                  <tr key={v.id} className="hover:bg-[var(--ism-surface-muted)]/35">
                    <td className="py-3 pr-4">
                      <span className="font-semibold text-[var(--ism-text)]">v{v.versionNumber} · {v.name}</span>
                      <span className="block text-[11.5px] text-[var(--ism-text-muted)]">
                        by {v.createdByName} · {formatNumber(v.totalPeriods)} periods
                      </span>
                    </td>
                    <td className="py-3 pr-4">
                      <Badge tone={statusTone(v.status)}>{v.status}</Badge>
                    </td>
                    <td className="py-3 pr-4 text-[var(--ism-text-secondary)] tabular-nums">
                      {v.sourceAlternativeCode ?? "—"} · {v.manualEditCount} edit(s)
                    </td>
                    <td className="py-3 pr-4 text-right font-semibold tabular-nums">
                      {v.qualityScore ?? "—"}
                    </td>
                    <td className="py-3 pr-4">
                      {v.stale ? (
                        <Badge tone="warning">
                          <AlertTriangle className="h-3 w-3" /> Stale r{v.snapshotConfigRevision}
                        </Badge>
                      ) : (
                        <Badge tone="success">Current r{v.snapshotConfigRevision}</Badge>
                      )}
                    </td>
                    <td className="py-3 pr-4 text-[12px] text-[var(--ism-text-secondary)]">
                      {new Date(v.updatedAt).toLocaleString()}
                    </td>
                    <td className="py-3 text-right">
                      <div className="inline-flex items-center gap-1">
                        <Link to={`/app/timetables/${v.id}`}>
                          <Button variant={v.status === "DRAFT" ? "primary" : "outline"} size="sm">
                            {v.status === "DRAFT" ? "Edit" : "View"}
                          </Button>
                        </Link>
                        {v.status === "SUPERSEDED" ? (
                          <Button
                            variant="ghost"
                            size="sm"
                            onClick={() => {
                              setCloneTarget({ item: v, mode: "restore" });
                              setCloneName(`Restored from v${v.versionNumber}`);
                            }}
                          >
                            <RotateCcw className="h-3.5 w-3.5" /> Restore
                          </Button>
                        ) : (
                          <Button
                            variant="ghost"
                            size="sm"
                            onClick={() => {
                              setCloneTarget({ item: v, mode: "duplicate" });
                              setCloneName(`${v.name} (Copy)`);
                            }}
                          >
                            <Copy className="h-3.5 w-3.5" />
                          </Button>
                        )}
                        {v.status === "DRAFT" && (
                          <Button
                            variant="ghost"
                            size="sm"
                            aria-label={`Delete draft ${v.name}`}
                            className="text-[var(--ism-danger)]"
                            onClick={() => {
                              if (window.confirm(`Permanently delete draft "${v.name}"? Published versions are unaffected.`)) {
                                deleteDraftMut.mutate(v.id);
                              }
                            }}
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </Button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      {/* Version Comparison Bar */}
      {allVersions.length >= 2 && (
        <Card className="p-5 space-y-3">
          <div className="flex items-center gap-2">
            <GitCompare className="h-4 w-4 text-[var(--ism-primary-text)]" />
            <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">Compare versions</h2>
          </div>
          <div className="flex flex-wrap items-center gap-2.5">
            <select
              aria-label="Left version to compare"
              value={compareLeft}
              onChange={(e) => setCompareLeft(e.target.value)}
              className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
            >
              <option value="">Select version A…</option>
              {allVersions.map((v) => (
                <option key={v.id} value={v.id}>v{v.versionNumber} · {v.name} ({v.status})</option>
              ))}
            </select>
            <span className="text-[12.5px] text-[var(--ism-text-muted)]">vs</span>
            <select
              aria-label="Right version to compare"
              value={compareRight}
              onChange={(e) => setCompareRight(e.target.value)}
              className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
            >
              <option value="">Select version B…</option>
              {allVersions.map((v) => (
                <option key={v.id} value={v.id}>v{v.versionNumber} · {v.name} ({v.status})</option>
              ))}
            </select>
            <Button
              variant="secondary"
              size="sm"
              disabled={!compareLeft || !compareRight || compareLeft === compareRight || compareMut.isPending}
              onClick={() => compareMut.mutate()}
            >
              <History className="h-3.5 w-3.5" /> Compare
            </Button>
          </div>
          {compareResult && (
            <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 p-3.5 text-[13px]">
              <strong>{compareResult.changedClassSlotCount}</strong> changed class-slot placement(s) between{" "}
              <strong>v{compareResult.leftVersion.versionNumber}</strong> and{" "}
              <strong>v{compareResult.rightVersion.versionNumber}</strong>
              {compareResult.qualityScoreDelta != null && (
                <span>
                  {" "}· Penalty delta:{" "}
                  <strong className={compareResult.qualityScoreDelta < 0 ? "text-[var(--ism-success)]" : compareResult.qualityScoreDelta > 0 ? "text-[var(--ism-danger)]" : ""}>
                    {compareResult.qualityScoreDelta > 0 ? "+" : ""}
                    {compareResult.qualityScoreDelta}
                  </strong>{" "}
                  (negative is better)
                </span>
              )}
            </div>
          )}
        </Card>
      )}

      <Dialog
        open={Boolean(cloneTarget)}
        onClose={() => setCloneTarget(null)}
        title={cloneTarget?.mode === "restore" ? "Restore as new draft" : "Duplicate timetable as draft"}
        description="Creates an independent editable draft preserving the original version and snapshot untouched."
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            cloneMut.mutate();
          }}
        >
          <Field label="New draft name" htmlFor="clone-name" required>
            <Input
              id="clone-name"
              value={cloneName}
              onChange={(e) => setCloneName(e.target.value)}
              required
              minLength={2}
              maxLength={120}
            />
          </Field>
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => setCloneTarget(null)}>Cancel</Button>
            <Button type="submit" disabled={cloneMut.isPending}>
              {cloneMut.isPending ? "Creating…" : "Create draft"}
            </Button>
          </div>
        </form>
      </Dialog>
    </div>
  );
}
