"use client";

// 素材管理。分发范围（15.1.3 / 15.1.4）是**素材行上的字段**，不是另一张表：
// 一份素材投给谁，和这份素材本身是一件事。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import { notify } from "@/lib/notify";
import type { Material } from "@/lib/types";
import { useMaterialKindMap, useMaterialScopeMap } from "@/components/status";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { StatusBadge } from "@/components/ui/status-badge";
import { Switch } from "@/components/ui/switch";
import { Toolbar } from "@/components/ui/toolbar";
import { PagedTable } from "@/components/ui/paged-table";
import { MaterialDrawer } from "./material-drawer";
import type { ContentsCopy } from "./copy";

export function MaterialTab({ c, canEdit }: { c: ContentsCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [kind, setKind] = useState("");
  const [scope, setScope] = useState("");
  /** null = 没开抽屉；material 为 null = 新增 */
  const [editing, setEditing] = useState<{ material: Material | null } | null>(null);
  const kindMap = useMaterialKindMap();
  const scopeMap = useMaterialScopeMap();

  const q = { keyword, kind, scope, page, size };
  const list = useQuery({ queryKey: ["materials", q], queryFn: () => api.listMaterials(q) });
  const publish = useMutation({
    mutationFn: (v: { no: string; published: boolean }) => api.setMaterialPublished(v.no, v.published),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["materials"] }); notify.success(c.toastPublished); },
  });
  const openNew = () => setEditing({ material: null });

  const columns: Column<Material>[] = [
    { header: c.colNo, cell: (m) => m.materialNo, numeric: true, align: "start" },
    { header: c.colTitle, cell: (m) => m.title, className: "whitespace-normal", width: "16rem" },
    { header: c.colKind, cell: (m) => <StatusBadge map={kindMap} value={m.kind} /> },
    {
      header: c.colContent,
      className: "whitespace-normal",
      width: "22rem",
      cell: (m) => <span className="line-clamp-1 text-muted-foreground">{m.content}</span>,
    },
    {
      header: c.colScope,
      // 范围是这份素材的一部分，不是另一张配置表 —— 所以直接摆在行上
      cell: (m) => (
        <span className="flex items-center gap-1">
          <StatusBadge map={scopeMap} value={m.scope} />
          {m.scopeRefs.length > 0 && <span className="text-muted-foreground">{m.scopeRefs.join("、")}</span>}
        </span>
      ),
    },
    { header: c.colDownloads, cell: (m) => m.downloads, numeric: true },
    { header: c.colCreatedAt, cell: (m) => fmtTime(m.createdAt) },
    {
      header: c.colPublished,
      cell: (m) => (
        <Switch checked={m.published} disabled={!canEdit} aria-label={fill(c.ariaPublish, { title: m.title })}
          onChange={(v) => publish.mutate({ no: m.materialNo, published: v })} />
      ),
    },
    {
      header: c.colActions,
      cell: (m) =>
        canEdit ? (
          <Button size="sm" variant="ghost" onClick={() => setEditing({ material: m })}>{c.actionEdit}</Button>
        ) : <span className="text-muted-foreground">—</span>,
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.notice}</HelpNote>

      <Toolbar
        search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }}
        searchPlaceholder={c.searchPlaceholder}
        onAdd={canEdit ? openNew : undefined}
        addLabel={c.addLabel}
      >
        <FilterSelect aria-label={c.filterKind} value={kind} onChange={(v) => { setKind(v); setPage(1); }} options={kindMap} allLabel={c.filterKindAll} />
        <FilterSelect aria-label={c.filterScope} value={scope} onChange={(v) => { setScope(v); setPage(1); }} options={scopeMap} allLabel={c.filterScopeAll} />
      </Toolbar>

      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(m) => m.materialNo}
        empty={c.empty}
        emptyAction={canEdit ? <Button size="sm" onClick={openNew}>{c.addLabel}</Button> : undefined}
      />

      {editing && <MaterialDrawer c={c} material={editing.material} onClose={() => setEditing(null)} />}
    </>
  );
}
