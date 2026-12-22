"use client";

// 商家角色模板：一张模板表。看详情、改草稿、发布、开放范围、关闭 / 归档各自独立，
// 每个写动作都带自己的变更原因（后端写进操作记录）。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { RoleTemplate, TemplateCommand } from "@/lib/api/contracts/iam";
import { notify } from "@/lib/notify";
import { useCopy } from "@/lib/use-copy";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { HelpNote } from "@/components/ui/help-note";
import { Toolbar } from "@/components/ui/toolbar";
import { TemplateDetailDrawer } from "./biz-role-detail";
import { TemplateFormDrawer, TemplateOpenDialog } from "./biz-role-forms";
import { IAM_COPY } from "./copy";

type Panel = { mode: "create" } | { mode: "view" | "edit"; row: RoleTemplate };

export function BizRolesSection({ canEdit, canPublish }: { canEdit: boolean; canPublish: boolean }) {
  const c = useCopy(IAM_COPY);
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const list = useQuery({ queryKey: ["catalog"], queryFn: () => api.templates() });
  const [panel, setPanel] = useState<Panel | null>(null);
  const [opening, setOpening] = useState<RoleTemplate | null>(null);

  const done = () => {
    void qc.invalidateQueries({ queryKey: ["catalog"] });
    setPanel(null);
    setOpening(null);
    notify.success(c.catalogSaved);
  };
  const run = useMutation({ mutationFn: (request: () => Promise<void>) => request(), onSuccess: done });

  /** 发布、关闭、归档、恢复：没有要改的内容，只写原因 */
  const ask = (r: RoleTemplate, title: string, danger: boolean, request: (cmd: TemplateCommand) => Promise<void>) => void confirm({
    title: `${title} · ${r.name}`, desc: `${c.templateInfo} ${c.adopters} ${r.adoptedCount}`, danger,
    requireReason: true, reasonHint: c.templateReason,
    action: (reason) => run.mutateAsync(() => request({ templateCode: r.templateCode, expectedVersion: r.lockVersion, reason })),
  });
  const setAvailability = (r: RoleTemplate, state: RoleTemplate["availability"], title: string) =>
    ask(r, title, r.availability !== "ARCHIVED", (cmd) =>
      api.setAvailability({ ...cmd, availability: state, audience: r.audience, entities: r.entities }));

  /** 列表「更多」与详情底栏用同一份动作，免得两处可用条件各写各的 */
  const actionsOf = (r: RoleTemplate) => {
    const archived = r.availability === "ARCHIVED";
    return [
      canPublish && !archived && r.draft
        && { label: c.publishTemplate, onSelect: () => ask(r, c.publishTemplate, false, (cmd) => api.publishTemplate(cmd)) },
      canPublish && !archived && r.publishedPoints.length > 0
        && { label: r.availability === "OPEN" ? c.applyScope : c.allow, onSelect: () => setOpening(r) },
      canPublish && archived
        && { label: c.restore, onSelect: () => setAvailability(r, "CLOSED", c.restore) },
      canPublish && r.availability === "OPEN"
        && { label: c.stop, danger: true, onSelect: () => setAvailability(r, "CLOSED", c.stop) },
      canPublish && r.availability === "CLOSED"
        && { label: c.archive, danger: true, onSelect: () => setAvailability(r, "ARCHIVED", c.archive) },
    ].filter((a) => !!a);
  };
  const editable = (r: RoleTemplate) => canEdit && r.availability !== "ARCHIVED";

  const columns: Column<RoleTemplate>[] = [
    { header: c.bizRoleCol, cell: (r) => <span>{r.name}<br /><small>{r.templateCode}</small></span> },
    { header: c.revision, cell: (r) => <>v{r.rev} · {r.draft ? c.draft : c.published}</> },
    { header: c.bizRolePerms, cell: (r) => r.points.length },
    { header: c.adopters, cell: (r) => r.adoptedCount },
    { header: c.templateScope, cell: (r) => <>{c[r.availability]} · {r.audience === "ALL" ? c.allMerchants : c.pilot}</> },
    {
      header: c.colActions,
      cell: (r) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setPanel({ mode: "view", row: r })}>{c.actionView}</Button>
          {editable(r) && <Button size="sm" variant="ghost" onClick={() => setPanel({ mode: "edit", row: r })}>{c.actionEdit}</Button>}
          <RowActions actions={actionsOf(r)} />
        </div>
      ),
    },
  ];

  return (
    <section className="space-y-3">
      <HelpNote>{c.templateInfo}</HelpNote>
      {canEdit && <Toolbar onAdd={() => setPanel({ mode: "create" })} addLabel={c.addTemplate} />}
      <DataTable columns={columns} rows={list.data} loading={list.isLoading} error={list.error}
        onRetry={() => list.refetch()} rowKey={(r) => r.templateCode} empty={c.bizRoleEmpty} />

      {panel?.mode === "view" && (
        <TemplateDetailDrawer c={c} row={panel.row} onClose={() => setPanel(null)} footer={
          editable(panel.row) || actionsOf(panel.row).length ? (
            <>
              {actionsOf(panel.row).map((a) => (
                <Button key={a.label} variant={"danger" in a ? "destructive" : "outline"} onClick={a.onSelect}>{a.label}</Button>
              ))}
              {editable(panel.row) && <Button onClick={() => setPanel({ mode: "edit", row: panel.row })}>{c.actionEdit}</Button>}
            </>
          ) : null
        } />
      )}
      {(panel?.mode === "create" || panel?.mode === "edit") && (
        <TemplateFormDrawer c={c} row={panel.mode === "edit" ? panel.row : null} onClose={() => setPanel(null)} onDone={done} />
      )}
      {opening && <TemplateOpenDialog c={c} row={opening} onClose={() => setOpening(null)} onDone={done} />}
      {dialog}
    </section>
  );
}
