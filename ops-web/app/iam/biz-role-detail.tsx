"use client";

// 角色模板详情：只读。基本信息、草稿与已发布的差异、权限、操作记录、版本记录。
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { RoleTemplate } from "@/lib/api/contracts/iam";
import { delta } from "@/lib/catalog";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import type { IamCopy } from "./copy";

export function TemplateDetailDrawer({ c, row, footer, onClose }: {
  c: IamCopy; row: RoleTemplate; footer: React.ReactNode; onClose: () => void;
}) {
  const audit = useQuery({ queryKey: ["catalog", "events", row.templateCode], queryFn: () => api.templateAudit(row.templateCode) });
  const history = useQuery({ queryKey: ["catalog", row.templateCode], queryFn: () => api.templateHistory(row.templateCode) });
  // 权限码的中文名
  const directory = useQuery({ queryKey: ["biz-roles"], queryFn: () => api.listBizRoles() });
  const change = delta(row.publishedPoints, row.points);
  const labelOf = (code: string) => directory.data?.points.find((p) => p.code === code)?.label;

  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={c.templateDetail} desc={`${row.name} · ${row.templateCode}`}
      width="w-[560px]" footer={footer}>
      <DrawerSection first title={c.templateBasics}>
        <FieldGrid>
          <Field className="mb-3" label={c.revision}>v{row.rev} · {row.draft ? c.draft : c.published}</Field>
          <Field className="mb-3" label={c.adopters}>{row.adoptedCount}</Field>
          <Field className="mb-3" label={c.templateScope}>{c[row.availability]} · {row.audience === "ALL" ? c.allMerchants : c.pilot}</Field>
          <Field className="mb-3" label={c.category}>{row.meta.category || "—"}</Field>
          <Field className="mb-3" label={c.industry}>{row.meta.industry || "—"}</Field>
          <Field className="mb-3" label={c.tier}>{row.meta.tier || "—"}</Field>
          <Field className="mb-3" label={c.sortNo}>{row.meta.sortNo}</Field>
        </FieldGrid>
        <Field className="mb-3" label={c.descriptionLabel}>{row.meta.description || "—"}</Field>
        {row.audience === "ALLOWLIST" && <Field className="mb-3" label={c.pilot}>{row.entities.join(", ") || "—"}</Field>}
      </DrawerSection>
      <DrawerSection title={c.bizRolePerms}>
        <Field className="mb-3" label={c.addedCodes}>{change.added.join(", ") || "—"}</Field>
        <Field className="mb-3" label={c.removedCodes}>{change.removed.join(", ") || "—"}</Field>
        <ul className="grid gap-1 sm:grid-cols-2">
          {row.points.map((p) => <li key={p}>{labelOf(p) ?? p} <small className="text-muted-foreground">{p}</small></li>)}
        </ul>
      </DrawerSection>
      <DrawerSection title={c.templateAudit}>
        {audit.data?.map((e, i) => <p key={i}>{e.time} · {e.actor} · {e.action} · {e.reason}</p>)}
      </DrawerSection>
      <DrawerSection title={c.past}>
        {history.data?.map((h) => <p key={h.rev}>v{h.rev} {h.name} · {h.points.join(", ")}</p>)}
      </DrawerSection>
    </Drawer>
  );
}
