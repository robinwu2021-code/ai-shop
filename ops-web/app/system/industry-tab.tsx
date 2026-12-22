"use client";

// 行业主数据（ADR-010）—— **已接真后端** `/ops/industries/**`。
//
// 它不是一张普通的字典表：**行业决定商家能不能以小微主体进件**。
// 微信的小微白名单按行业给，判错一次商家就是进件被拒 ——
// 而那时他已经开完店、上完架，回头改主体要重走一遍开户。
//
// 所以这一页的每个开关都是单独的动作，弹窗里说清影响，而不是一排裸开关。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { Industry } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { Badge } from "@/components/ui/badge";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { HelpNote } from "@/components/ui/help-note";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { SystemCopy } from "./copy";

type Channel = "WECHAT" | "ALIPAY";

const microAllowed = (i: Industry, ch: Channel) => (ch === "WECHAT" ? i.wechatMicroAllowed : i.alipayMicroAllowed);
const microLabel = (c: SystemCopy, i: Industry, ch: Channel) => (ch === "WECHAT"
  ? (i.wechatMicroAllowed ? c.indWechatOff : c.indWechatOn)
  : (i.alipayMicroAllowed ? c.indAlipayOff : c.indAlipayOn));

export function IndustryTab({ c, canWrite }: { c: SystemCopy; canWrite: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [micro, setMicro] = useState<{ row: Industry; channel: Channel } | null>(null);

  const list = useQuery({ queryKey: ["industries"], queryFn: () => api.listIndustries() });
  const done = () => { qc.invalidateQueries({ queryKey: ["industries"] }); notify.success(c.indSaved); };

  const enabled = useMutation({
    mutationFn: (v: { industry: string; enabled: boolean }) => api.setIndustryEnabled(v.industry, v.enabled),
    onSuccess: done,
  });
  const points = useMutation({
    mutationFn: (v: { industry: string; forced: boolean }) => api.setIndustryPointsForced(v.industry, v.forced),
    onSuccess: done,
  });

  const togglePoints = (i: Industry) => void confirm({
    title: `${i.pointsForced ? c.indPointsOff : c.indPointsOn} · ${i.name}`, desc: c.indPointsNote,
    action: () => points.mutateAsync({ industry: i.industry, forced: !i.pointsForced }),
  });
  // 停用不影响存量：不说清楚的话，没人敢点这个按钮
  const toggleEnabled = (i: Industry) => void confirm({
    title: fill(i.enabled ? c.disableTitle : c.enableTitle, { name: i.name }),
    desc: i.enabled ? c.indDisableNote : c.indEnableNote, danger: i.enabled,
    action: () => enabled.mutateAsync({ industry: i.industry, enabled: !i.enabled }),
  });

  const yesNo = (v: boolean) =>
    v ? <Badge tone="success">{c.indAllowed}</Badge> : <Badge tone="danger">{c.indNotAllowed}</Badge>;

  const columns: Column<Industry>[] = [
    { header: c.indColCode, cell: (i) => i.industry, numeric: true, align: "start" },
    { header: c.indColName, cell: (i) => i.name },
    { header: c.indSort, cell: (i) => i.sort, numeric: true },
    { header: c.indColEnabled, cell: (i) => (i.enabled ? <Badge tone="success">{c.indEnabled}</Badge> : <Badge>{c.indDisabled}</Badge>) },
    { header: c.indColWechat, cell: (i) => yesNo(i.wechatMicroAllowed) },
    { header: c.indColAlipay, cell: (i) => yesNo(i.alipayMicroAllowed) },
    { header: c.indColPoints, cell: (i) => (i.pointsForced ? <Badge tone="warning">{c.indForced}</Badge> : "—") },
    { header: c.indColRemark, cell: (i) => i.remark ?? "—" },
    ...(canWrite ? [{
      header: c.indColActions,
      cell: (i: Industry) => (
        <RowActions actions={[
          { label: microLabel(c, i, "WECHAT"), onSelect: () => setMicro({ row: i, channel: "WECHAT" }) },
          { label: microLabel(c, i, "ALIPAY"), onSelect: () => setMicro({ row: i, channel: "ALIPAY" }) },
          { label: i.pointsForced ? c.indPointsOff : c.indPointsOn, onSelect: () => togglePoints(i) },
          { label: i.enabled ? c.indDisableAct : c.indEnableAct, danger: i.enabled, onSelect: () => toggleEnabled(i) },
        ]} />
      ),
    }] : []),
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.indNotice}</HelpNote>
      <DataTable
        columns={columns}
        rows={list.data}
        loading={list.isLoading}
        error={list.error}
        onRetry={() => list.refetch()}
        rowKey={(i) => i.industry}
        empty={c.indEmpty}
      />
      {micro && (
        <MicroDialog c={c} row={micro.row} channel={micro.channel}
          onClose={() => setMicro(null)} onDone={() => { setMicro(null); done(); }} />
      )}
      {dialog}
    </>
  );
}

/** 开关某个通道的小微准入。备注是整行共用的一条，所以预填现有的 —— 空着打开会让人把旧依据覆盖掉 */
function MicroDialog({ c, row, channel, onClose, onDone }: {
  c: SystemCopy; row: Industry; channel: Channel; onClose: () => void; onDone: () => void;
}) {
  const [remark, setRemark] = useState(row.remark ?? "");
  const allowed = microAllowed(row, channel);
  const save = useMutation({
    mutationFn: () => api.setIndustryMicroAllowed(row.industry, channel, !allowed, remark),
    onSuccess: onDone,
  });
  const title = microLabel(c, row, channel);
  return (
    <FormDialog open title={title} desc={`${row.name} · ${row.industry}`} onClose={onClose}
      submitText={title} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ind-remark">{c.indRemarkLabel}</Label>
        <Textarea id="ind-remark" value={remark} onChange={setRemark} placeholder={c.indRemarkPh} />
      </div>
    </FormDialog>
  );
}
