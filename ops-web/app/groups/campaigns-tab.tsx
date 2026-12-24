"use client";

// 商家团：核心表是团单。详情只读；通过没有要填的、驳回只填一句理由，各走一个确认框。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money } from "@/lib/utils";
import type { GroupCampaign } from "@/lib/types";
import { GroupStatusBadge, useGroupStatusMap } from "@/components/status";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { Drawer, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Progress } from "@/components/ui/progress";
import { Toolbar } from "@/components/ui/toolbar";
import type { GroupsCopy } from "./copy";

export function CampaignsTab({ c, canAudit }: { c: GroupsCopy; canAudit: boolean }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const statusMap = useGroupStatusMap();
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<GroupCampaign | null>(null);

  const q = { keyword, status, page, size };
  const list = useQuery({ queryKey: ["groups", q], queryFn: () => api.listGroupCampaigns(q) });

  const audit = useMutation({
    mutationFn: (v: { groupNo: string; pass: boolean; reason?: string }) => api.auditGroupCampaign(v.groupNo, v.pass, v.reason),
    onSuccess: (g) => {
      qc.invalidateQueries({ queryKey: ["groups"] });
      setCurrent(null);
      notify.success(g.status === "OPEN" ? c.toastAuditPassed : c.toastAuditRejected);
    },
  });
  const { confirm, dialog } = useConfirm();
  const nameOf = (g: GroupCampaign) => `${g.merchantName} · ${g.skuTitle}`;
  const askPass = (g: GroupCampaign) => void confirm({
    title: fill(c.passTitle, { name: nameOf(g) }), desc: c.auditHint, confirmText: c.btnPass,
    action: () => audit.mutateAsync({ groupNo: g.groupNo, pass: true }),
  });
  const askReject = (g: GroupCampaign) => void confirm({
    title: fill(c.rejectTitle, { name: nameOf(g) }), danger: true, confirmText: c.btnReject,
    requireReason: true, reasonHint: c.rejectReasonHint,
    action: (reason) => audit.mutateAsync({ groupNo: g.groupNo, pass: false, reason }),
  });
  const auditable = (g: GroupCampaign) => canAudit && g.status === "PENDING";

  const columns: Column<GroupCampaign>[] = [
    { header: c.colGroupNo, cell: (g) => g.groupNo, numeric: true, align: "start" },
    { header: c.colMerchant, cell: (g) => g.merchantName },
    { header: c.colSku, cell: (g) => g.skuTitle },
    { header: c.colOriginPrice, cell: (g) => money(g.originPrice), numeric: true },
    {
      header: c.colGroupPrice,
      numeric: true,
      // 折扣力度直接算出来：运营判「这个团有没有诚意」看的是这个数，不是两个价
      cell: (g) => (
        <span>
          {money(g.groupPrice)}
          <span className="ms-1 text-muted-foreground">
            （{Math.round((1 - g.groupPrice / g.originPrice) * 100)}% off）
          </span>
        </span>
      ),
    },
    {
      header: c.colProgress,
      width: "13rem",
      cell: (g) => (
        <div className="flex items-center gap-2">
          <Progress value={g.joined} total={g.minCount} showText={false} className="w-20" />
          <span className="tabular-nums text-muted-foreground">{g.joined} / {g.minCount}</span>
        </div>
      ),
    },
    { header: c.colEndAt, cell: (g) => fmtTime(g.endAt) },
    { header: c.colStatus, cell: (g) => <GroupStatusBadge value={g.status} /> },
    {
      header: c.colActions,
      cell: (g) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(g)}>{t("common.detail")}</Button>
          {auditable(g) && <Button size="sm" variant="ghost" onClick={() => askPass(g)}>{c.btnPass}</Button>}
          <RowActions actions={[auditable(g) && { label: c.btnReject, danger: true, onSelect: () => askReject(g) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchCampaigns}>
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(g) => g.groupNo} empty={c.emptyCampaigns}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? nameOf(current) : ""}
        desc={current?.groupNo}
        footer={current && auditable(current) ? (
          <>
            <Button variant="destructive" onClick={() => askReject(current)}>{c.btnReject}</Button>
            <Button onClick={() => askPass(current)}>{c.btnPass}</Button>
          </>
        ) : null}
      >
        {current && (
          <FieldGrid>
            <Field className="mb-3" label={c.colStatus}><GroupStatusBadge value={current.status} /></Field>
            <Field className="mb-3" label={c.colProgress}>{current.joined} / {current.minCount}</Field>
            <Field className="mb-3" label={c.colOriginPrice}>{money(current.originPrice)}</Field>
            <Field className="mb-3" label={c.colGroupPrice}>{money(current.groupPrice)}</Field>
            <Field className="mb-3" label={c.fieldMinCount}>{current.minCount}</Field>
            <Field className="mb-3" label={c.fieldEndAt}>{fmtTime(current.endAt)}</Field>
          </FieldGrid>
        )}
      </Drawer>
      {dialog}
    </>
  );
}
