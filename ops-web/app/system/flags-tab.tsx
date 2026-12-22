"use client";

// 系统参数：一张功能开关表。开关与灰度比例各走各的入口 ——
// 此前比例是行内输入框，拨一下开关会把旁边没保存的比例一起提交。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { FeatureFlag } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { HelpNote } from "@/components/ui/help-note";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { SystemCopy } from "./copy";

const validPercent = (v: string) => v.trim() !== "" && Number(v) >= 0 && Number(v) <= 100;

export function FlagsTab({ c, canEnv }: { c: SystemCopy; canEnv: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [editing, setEditing] = useState<{ flag: FeatureFlag; percent: string } | null>(null);
  const flags = useQuery({ queryKey: ["flags"], queryFn: () => api.listFeatureFlags() });
  const save = useMutation({
    mutationFn: (v: { key: string; enabled: boolean; percent: number }) => api.saveFeatureFlag(v.key, v.enabled, v.percent),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["flags"] });
      setEditing(null);
      notify.success(c.toastFlagSaved);
    },
  });
  const toggle = (f: FeatureFlag) => void confirm({
    title: fill(f.enabled ? c.disableTitle : c.enableTitle, { name: f.name }),
    desc: fill(c.flagToggleDesc, { n: f.rolloutPercent }), danger: f.enabled,
    action: () => save.mutateAsync({ key: f.key, enabled: !f.enabled, percent: f.rolloutPercent }),
  });

  const columns: Column<FeatureFlag>[] = [
    { header: c.colFlag, cell: (f) => f.name },
    { header: c.colKey, cell: (f) => <code className="txt-caption">{f.key}</code> },
    { header: c.colPercent, numeric: true, cell: (f) => `${f.rolloutPercent}%` },
    { header: c.colEnabled, cell: (f) => <Badge tone={f.enabled ? "success" : "muted"}>{f.enabled ? c.stateOn : c.stateOff}</Badge> },
    { header: c.colUpdatedAt, cell: (f) => fmtTime(f.updatedAt) },
    ...(canEnv ? [{
      header: c.colActions,
      cell: (f: FeatureFlag) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setEditing({ flag: f, percent: String(f.rolloutPercent) })}>{c.actEditPercent}</Button>
          <RowActions actions={[{ label: f.enabled ? c.actDisable : c.actEnable, danger: f.enabled, onSelect: () => toggle(f) }]} />
        </div>
      ),
    }] : []),
  ];

  return (
    <>
      {!canEnv && <ReadOnlyNotice what={c.flagsReadOnlyWhat} perm="system:env:switch" note={c.flagsReadOnlyNote} className="mb-3" />}
      <HelpNote className="mb-3">{c.flagsNotice}</HelpNote>
      <DataTable
        columns={columns} rows={flags.data} loading={flags.isLoading}
        error={flags.error} onRetry={() => flags.refetch()}
        rowKey={(f) => f.key}
        empty={c.flagsEmpty}
      />
      {editing && (
        <FormDialog
          open title={c.actEditPercent} desc={editing.flag.name} onClose={() => setEditing(null)}
          submitText={c.btnSavePercent} submitting={save.isPending} disabled={!validPercent(editing.percent)}
          onSubmit={() => save.mutate({ key: editing.flag.key, enabled: editing.flag.enabled, percent: Number(editing.percent) })}
        >
          <div className="space-y-1">
            <Label htmlFor="ff-percent" required>{c.colPercent}</Label>
            <Input id="ff-percent" className="w-full" inputMode="decimal" placeholder="0–100" value={editing.percent}
              onChange={(e) => { const percent = e.target.value; setEditing((p) => p && { ...p, percent }); }} />
          </div>
        </FormDialog>
      )}
      {dialog}
    </>
  );
}
