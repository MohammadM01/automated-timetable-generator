import { useMemo, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Edit3, Plus, Search, Trash2 } from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import {
  formatCategoryLabel,
  SUBJECT_CATEGORIES,
  SUBJECT_COLOR_SWATCHES,
} from "../../lib/schoolConfig/helpers";
import { useAuth } from "../auth/AuthProvider";
import { subjectsApi } from "./subjectsApi";
import { dataManagementApi, type DeletionPreviewResponse } from "../data-management/dataManagementApi";
import { RecordDeleteDialog } from "../data-management/RecordDeleteDialog";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import type { SubjectCategory, SubjectResponse } from "../../types/schoolConfigApi";

export default function SubjectsPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const queryClient = useQueryClient();
  const toast = useToast();

  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState<"ALL" | "ACTIVE" | "INACTIVE">("ALL");
  const [actionError, setActionError] = useState<ApiClientError | null>(null);

  const [dialogOpen, setDialogOpen] = useState(false);
  const [editing, setEditing] = useState<{ item: SubjectResponse; etag: string | null } | null>(null);
  const [code, setCode] = useState("");
  const [name, setName] = useState("");
  const [colorHex, setColorHex] = useState(SUBJECT_COLOR_SWATCHES[0]);
  const [category, setCategory] = useState<SubjectCategory>("CORE");
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set());
  const [deleteTarget, setDeleteTarget] = useState<SubjectResponse | null>(null);
  const [deletePreview, setDeletePreview] = useState<DeletionPreviewResponse | null>(null);
  const [deleteLoading, setDeleteLoading] = useState(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);

  const subjectsQuery = useQuery({
    queryKey: ["school", schoolId, "subjects-all"],
    queryFn: ({ signal }) => subjectsApi.listSubjects({ size: 200 }, signal),
    enabled: Boolean(schoolId),
  });

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (subjectsQuery.data?.items ?? []).filter((s) => {
      if (statusFilter === "ACTIVE" && !s.active) return false;
      if (statusFilter === "INACTIVE" && s.active) return false;
      if (q && !`${s.code} ${s.name} ${s.category}`.toLowerCase().includes(q)) return false;
      return true;
    });
  }, [subjectsQuery.data, search, statusFilter]);

  function invalidate() {
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "subjects-all"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "subjects-count"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "subjects"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year"] });
  }

  const saveMut = useMutation({
    mutationFn: () => {
      if (editing) {
        return subjectsApi.updateSubject(
          editing.item.id,
          { name: name.trim(), colorHex, category },
          editing.etag
        );
      }
      return subjectsApi.createSubject({
        code: code.trim().toUpperCase(),
        name: name.trim(),
        colorHex,
        category,
      });
    },
    onSuccess: () => {
      setActionError(null);
      setDialogOpen(false);
      setEditing(null);
      invalidate();
      toast.notify({ title: editing ? "Subject updated" : "Subject created", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const toggleMut = useMutation({
    mutationFn: async (s: SubjectResponse) => {
      const fresh = await subjectsApi.getSubject(s.id);
      return subjectsApi.updateSubject(s.id, { active: !s.active }, fresh.etag);
    },
    onSuccess: (_, s) => {
      setActionError(null);
      invalidate();
      toast.notify({ title: s.active ? `Deactivated ${s.name}` : `Activated ${s.name}`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  async function openDelete(s: SubjectResponse) {
    setDeleteTarget(s);
    setDeletePreview(null);
    setDeleteError(null);
    setDeleteLoading(true);
    try {
      setDeletePreview(await dataManagementApi.previewSubjectDeletion(s.id));
    } catch (err) {
      setDeleteError(err instanceof ApiClientError ? err.message : "Could not load dependencies.");
    } finally {
      setDeleteLoading(false);
    }
  }

  const deleteMut = useMutation({
    mutationFn: (vars: { id: string; cascade: boolean }) => dataManagementApi.deleteSubject(vars.id, vars.cascade),
    onSuccess: (res) => {
      setDeleteTarget(null);
      setDeletePreview(null);
      setSelectedIds((prev) => { const n = new Set(prev); n.delete(res.entityId); return n; });
      invalidate();
      toast.notify({ title: "Subject deleted", description: res.message, tone: "success" });
    },
    onError: (err) => setDeleteError(err instanceof ApiClientError ? err.message : "Delete failed."),
  });

  const bulkMut = useMutation({
    mutationFn: (action: "ACTIVATE" | "DEACTIVATE" | "DELETE") =>
      dataManagementApi.bulkSubjects(action, Array.from(selectedIds), action === "DELETE"),
    onSuccess: (res) => {
      setSelectedIds(new Set());
      invalidate();
      toast.notify({ title: `Updated ${res.succeededCount}/${res.requestedCount} subject(s)`, tone: res.failedCount > 0 ? "info" : "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  function openNew() {
    setActionError(null);
    setEditing(null);
    setCode("");
    setName("");
    setColorHex(SUBJECT_COLOR_SWATCHES[(subjectsQuery.data?.items.length ?? 0) % SUBJECT_COLOR_SWATCHES.length]);
    setCategory("CORE");
    setDialogOpen(true);
  }

  async function openEdit(s: SubjectResponse) {
    setActionError(null);
    try {
      const fresh = await subjectsApi.getSubject(s.id);
      setEditing({ item: fresh.data, etag: fresh.etag });
      setCode(fresh.data.code);
      setName(fresh.data.name);
      setColorHex(fresh.data.colorHex);
      setCategory(fresh.data.category);
      setDialogOpen(true);
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err : null);
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Subjects catalogue
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Maintain reusable school-wide subjects used across curriculum, eligibility, and assignments.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <ExcelActionsBar
            scope="SUBJECTS"
            title="Import subjects from Excel"
            description="Add or update school-wide subjects from a spreadsheet."
            schoolId={schoolId}
            requiresAcademicYear={false}
          />
          <Button size="sm" onClick={openNew}>
            <Plus className="h-4 w-4" /> Add subject
          </Button>
        </div>
      </div>

      {actionError && (
        <ErrorPanel
          title={actionError.isStaleVersion ? "Version conflict (412)" : "Could not save subject"}
          message={actionError.message}
          correlationId={actionError.correlationId}
          onRetry={() => {
            setActionError(null);
            void subjectsQuery.refetch();
          }}
        />
      )}

      <Card className="p-5">
        <div className="flex flex-wrap items-center justify-between gap-3 mb-4">
          <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">
            Subjects ({filtered.length})
          </h2>
          <div className="flex flex-wrap items-center gap-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--ism-text-muted)]" />
              <Input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Search code or name…"
                className="h-9 w-52 pl-8 text-[13px]"
                aria-label="Search subjects"
              />
            </div>
            <select
              aria-label="Filter subjects by status"
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value as "ALL" | "ACTIVE" | "INACTIVE")}
              className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
            >
              <option value="ALL">All statuses</option>
              <option value="ACTIVE">Active</option>
              <option value="INACTIVE">Inactive</option>
            </select>
          </div>
        </div>

        {selectedIds.size > 0 && (
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--ism-primary)]/30 bg-[var(--ism-primary-soft)]/50 px-3.5 py-2 text-[12.5px]">
            <span className="font-semibold text-[var(--ism-text)]">{selectedIds.size} selected</span>
            <div className="flex flex-wrap gap-1.5">
              <Button size="sm" variant="outline" onClick={() => bulkMut.mutate("ACTIVATE")}>Activate</Button>
              <Button size="sm" variant="outline" onClick={() => bulkMut.mutate("DEACTIVATE")}>Deactivate</Button>
              <Button size="sm" variant="danger" onClick={() => { if (window.confirm(`Permanently delete ${selectedIds.size} selected subject(s) and their dependent assignments/curriculum?`)) bulkMut.mutate("DELETE"); }}>
                <Trash2 className="h-3.5 w-3.5" /> Delete
              </Button>
              <Button size="sm" variant="ghost" onClick={() => setSelectedIds(new Set())}>Clear</Button>
            </div>
          </div>
        )}

        {subjectsQuery.isLoading ? (
          <div className="space-y-2">{[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-11 w-full" />)}</div>
        ) : filtered.length === 0 ? (
          <p className="py-8 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
            No subjects found. Add your first subject (e.g. <code>MATH</code> — Mathematics).
          </p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[620px] text-left text-[13.5px]">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[12px] font-medium text-[var(--ism-text-muted)]">
                  <th className="w-10 py-2.5 pr-2">
                    <input
                      type="checkbox"
                      aria-label="Select all visible subjects"
                      checked={filtered.length > 0 && filtered.every((x) => selectedIds.has(x.id))}
                      onChange={() => {
                        const all = filtered.every((x) => selectedIds.has(x.id));
                        setSelectedIds(all ? new Set() : new Set(filtered.map((x) => x.id)));
                      }}
                      className="h-4 w-4 accent-[var(--ism-primary)]"
                    />
                  </th>
                  <th className="py-2.5 pr-4">Subject</th>
                  <th className="py-2.5 pr-4">Code</th>
                  <th className="py-2.5 pr-4">Category</th>
                  <th className="py-2.5 pr-4">Status</th>
                  <th className="py-2.5 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {filtered.map((s) => (
                  <tr key={s.id} className="hover:bg-[var(--ism-surface-muted)]/35">
                    <td className="w-10 py-3 pr-2">
                      <input
                        type="checkbox"
                        aria-label={`Select ${s.name}`}
                        checked={selectedIds.has(s.id)}
                        onChange={() => setSelectedIds((prev) => { const n = new Set(prev); if (n.has(s.id)) n.delete(s.id); else n.add(s.id); return n; })}
                        className="h-4 w-4 accent-[var(--ism-primary)]"
                      />
                    </td>
                    <td className="py-3 pr-4">
                      <span className="inline-flex items-center gap-2.5 font-medium text-[var(--ism-text)]">
                        <span
                          className="h-3 w-3 shrink-0 rounded-full"
                          style={{ backgroundColor: s.colorHex }}
                          aria-hidden="true"
                        />
                        {s.name}
                      </span>
                    </td>
                    <td className="py-3 pr-4 font-mono text-[12.5px] text-[var(--ism-text-secondary)]">{s.code}</td>
                    <td className="py-3 pr-4 text-[var(--ism-text-secondary)]">{formatCategoryLabel(s.category)}</td>
                    <td className="py-3 pr-4">
                      <Badge tone={s.active ? "success" : "neutral"}>{s.active ? "Active" : "Inactive"}</Badge>
                    </td>
                    <td className="py-3 text-right">
                      <div className="inline-flex items-center gap-1.5">
                        <Button variant="ghost" size="sm" onClick={() => void openEdit(s)}>
                          <Edit3 className="h-3.5 w-3.5" /> Edit
                        </Button>
                        <Button variant="ghost" size="sm" onClick={() => toggleMut.mutate(s)}>
                          {s.active ? "Deactivate" : "Activate"}
                        </Button>
                        <Button variant="ghost" size="sm" aria-label={`Delete ${s.name}`} className="text-[var(--ism-danger)]" onClick={() => void openDelete(s)}>
                          <Trash2 className="h-3.5 w-3.5" />
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <Dialog
        open={dialogOpen}
        onClose={() => setDialogOpen(false)}
        title={editing ? `Edit ${editing.item.name}` : "Add subject"}
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            saveMut.mutate();
          }}
        >
          <Field label="Subject code" htmlFor="subj-code" required hint="Unique short code (e.g. ENG, MATH, SCI).">
            <Input
              id="subj-code"
              value={code}
              onChange={(e) => setCode(e.target.value)}
              disabled={Boolean(editing)}
              required
              maxLength={24}
              placeholder="MATH"
            />
          </Field>
          <Field label="Subject name" htmlFor="subj-name" required>
            <Input
              id="subj-name"
              value={name}
              onChange={(e) => setName(e.target.value)}
              required
              maxLength={100}
              placeholder="Mathematics"
            />
          </Field>
          <Field label="Category" htmlFor="subj-cat" required>
            <select
              id="subj-cat"
              value={category}
              onChange={(e) => setCategory(e.target.value as SubjectCategory)}
              className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
            >
              {SUBJECT_CATEGORIES.map((c) => (
                <option key={c.value} value={c.value}>{c.label}</option>
              ))}
            </select>
          </Field>
          <Field label="Color badge" htmlFor="subj-color">
            <div className="flex flex-wrap items-center gap-2">
              {SUBJECT_COLOR_SWATCHES.map((hex) => (
                <button
                  key={hex}
                  type="button"
                  aria-label={`Select color ${hex}`}
                  onClick={() => setColorHex(hex)}
                  className={cn(
                    "h-7 w-7 rounded-full border-2 cursor-pointer transition-transform",
                    colorHex.toUpperCase() === hex.toUpperCase()
                      ? "border-[var(--ism-text)] scale-110"
                      : "border-transparent"
                  )}
                  style={{ backgroundColor: hex }}
                />
              ))}
              <Input
                id="subj-color"
                value={colorHex}
                onChange={(e) => setColorHex(e.target.value)}
                className="h-8 w-28 font-mono text-[12.5px]"
                maxLength={7}
              />
            </div>
          </Field>
          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={() => setDialogOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={saveMut.isPending}>
              {saveMut.isPending ? "Saving…" : editing ? "Save changes" : "Create subject"}
            </Button>
          </div>
        </form>
      </Dialog>

      <RecordDeleteDialog
        open={deleteTarget !== null}
        preview={deletePreview}
        loading={deleteLoading}
        submitting={deleteMut.isPending}
        error={deleteError}
        onClose={() => { setDeleteTarget(null); setDeletePreview(null); setDeleteError(null); }}
        onDeactivate={deleteTarget ? () => { const t = deleteTarget; setDeleteTarget(null); toggleMut.mutate(t); } : undefined}
        onConfirmDelete={(cascade) => deleteTarget && deleteMut.mutate({ id: deleteTarget.id, cascade })}
      />
    </div>
  );
}
