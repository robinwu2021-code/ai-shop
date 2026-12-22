"use client";

// 区划维护（人工）。
//
// 官方数据停更（统计局 2024-10 起不再公开），之后真实发生的区划调整
// —— 新设街道/镇、撤并、更名 —— 只能在这里手工维护。
//
// 三个动作的分寸：
//   · 新增：层级由父级推导，生成码带字母段（父码+X+序号），与官方纯数字码永不冲突；
//   · 停用：只影响新选择，存量商家的经营范围不动（与行业停用同一口径）。
//     **不级联** —— 一次误操作不该波及几十个街道，而恢复时没人记得原来哪些是停的；
//   · 改名：不动码，存量引用不受影响。
//
// 这一屏同时是 enabled 那一列的**第一个消费界面**：它带着「开城开关」的注释
// 上线两年，此前全仓没有任何写入口。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { Region } from "@/lib/types";
import { DataTable, type Column } from "@/components/ui/data-table";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Toolbar } from "@/components/ui/toolbar";
import type { COMMUNITIES_COPY } from "./copy";

type Copy = (typeof COMMUNITIES_COPY)["zh"];

export function RegionTab({ c, canDecide }: { c: Copy; canDecide: boolean }) {
  const qc = useQueryClient();
  // 面包屑：从省级往下钻，一次一层 —— 66 万行的树不可能整棵渲染
  const [trail, setTrail] = useState<Region[]>([]);
  const parent = trail[trail.length - 1]?.regionCode;
  /** 名称弹窗：改名（带被改的那条）或在当前层新增下级 */
  const [naming, setNaming] = useState<{ mode: "rename"; region: Region } | { mode: "create"; parentNo: string } | null>(null);
  const { confirm, dialog } = useConfirm();

  const list = useQuery({
    queryKey: ["opsRegions", parent ?? ""],
    // enabledOnly=false：维护面必须看得见停用的，否则再也开不回来
    queryFn: () => api.listRegions(parent, false),
  });

  const refresh = () => qc.invalidateQueries({ queryKey: ["opsRegions"] });

  const toggle = useMutation({
    mutationFn: (r: Region) => api.toggleRegion(r.regionCode, !r.enabled),
    onSuccess: () => { refresh(); notify.success(c.rgToggled); },
  });

  const columns: Column<Region>[] = [
    {
      header: c.colRgNodeName,
      cell: (r) =>
        r.hasChild ? (
          <button className="focus-ring link" onClick={() => setTrail([...trail, r])}>{r.name} ›</button>
        ) : (
          <span>{r.name}</span>
        ),
    },
    // 区划码是标识符不是数量：人从左往右按层级读它，右对齐反而把层级对错位。
    // 显式写 align 也是给 /dev/pages 的信号：这一列的对齐是判断过的，别再猜。
    { header: c.colRgNodeCode, align: "start",
      cell: (r) => <span className="font-mono text-muted-foreground">{r.regionCode}</span> },
    {
      header: c.colRgNodeState,
      cell: (r) => (
        <Badge tone={r.enabled ? "success" : "muted"}>{r.enabled ? c.rgEnabled : c.rgDisabled}</Badge>
      ),
    },
    {
      header: c.colActions,
      cell: (r) =>
        canDecide ? (
          <div className="flex items-center gap-2">
            <Button size="sm" variant="ghost" onClick={() => setNaming({ mode: "rename", region: r })}>{c.rgRename}</Button>
            {!r.enabled && (
              <Button size="sm" variant="ghost" disabled={toggle.isPending} onClick={() => toggle.mutate(r)}>{c.rgEnable}</Button>
            )}
            <RowActions actions={[
              r.enabled && {
                label: c.rgDisable, danger: true,
                onSelect: () => void confirm({
                  title: fill(c.rgDisableTitle, { name: r.name }), desc: c.rgDisableDesc,
                  danger: true, confirmText: c.rgDisable,
                  action: () => toggle.mutateAsync(r),
                }),
              },
            ]} />
          </div>
        ) : null,
    },
  ];

  // 街道/镇不再有下级（村是聚落，归社区网格那个 tab 管）
  const atStreet = trail[trail.length - 1]?.level === "STREET";

  return (
    <>
      <Toolbar>
        <span className="flex flex-wrap items-center gap-1 txt-body">
          <button className="focus-ring link" onClick={() => setTrail([])}>{c.rgRoot}</button>
          {trail.map((x, i) => (
            <span key={x.regionCode}>
              {" / "}
              <button className="focus-ring link" onClick={() => setTrail(trail.slice(0, i + 1))}>{x.name}</button>
            </span>
          ))}
        </span>
        {canDecide && parent && !atStreet && (
          <Button size="sm" className="ms-auto" onClick={() => setNaming({ mode: "create", parentNo: parent })}>{c.rgAdd}</Button>
        )}
      </Toolbar>

      <DataTable
        columns={columns}
        rows={list.data}
        loading={list.isLoading}
        error={list.error}
        onRetry={() => list.refetch()}
        rowKey={(r) => r.regionCode}
        empty={atStreet ? c.rgStreetLeaf : c.rgEmpty}
      />

      {naming && (
        <NameDialog c={c} target={naming} onClose={() => setNaming(null)}
          onDone={() => { setNaming(null); refresh(); }} />
      )}
      {dialog}
    </>
  );
}

/** 改名与新增下级都只填一个名称，共用一个弹窗 */
function NameDialog({ c, target, onClose, onDone }: {
  c: Copy;
  target: { mode: "rename"; region: Region } | { mode: "create"; parentNo: string };
  onClose: () => void;
  onDone: () => void;
}) {
  const renaming = target.mode === "rename";
  const [name, setName] = useState(renaming ? target.region.name : "");
  const save = useMutation({
    mutationFn: async () => {
      if (target.mode === "rename") await api.renameRegion(target.region.regionCode, name.trim());
      else await api.createRegion(target.parentNo, name.trim());
    },
    onSuccess: () => { notify.success(renaming ? c.rgRenamed : c.rgCreated); onDone(); },
  });
  return (
    <FormDialog open title={renaming ? c.rgRename : c.rgAddTitle}
      desc={renaming ? `${target.region.name} · ${target.region.regionCode}` : undefined} onClose={onClose}
      submitText={c.rgSave} disabled={!name.trim()} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="rg-name" required>{c.colRgNodeName}</Label>
        <Input id="rg-name" className="w-full" value={name} placeholder={c.rgAddPh} onChange={(e) => setName(e.target.value)} />
      </div>
    </FormDialog>
  );
}
