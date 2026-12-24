"use client";

// 店招审核（P-10.1）：店招图 / 公告 / 经营覆盖三种待审内容。核心表 mch_store_audit。
// 详情只读；通过、驳回各一个确认框，操作列与详情底栏都能打开。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { StorePageAudit } from "@/lib/types";
import { StoreAuditStatusBadge, useStoreAuditStatusMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import type { Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { StoresCopy as Copy } from "./copy";

/** 三种待审内容的标签。写成函数是因为它在列表、详情标题两处都要用 —— 两处各写一遍必然分岔 */
function kindLabel(kind: string, c: Copy) {
  if (kind === "BANNER") return c.kindBanner;
  if (kind === "SERVICE_AREA") return c.kindArea;
  return c.kindNotice;
}

const KIND_OPTIONS = (c: Copy) => [
  { value: "BANNER", label: c.kindBanner },
  { value: "NOTICE", label: c.kindNotice },
  { value: "SERVICE_AREA", label: c.kindArea },
];

export function AuditTab({ c, canAudit }: { c: Copy; canAudit: boolean }) {
  const qc = useQueryClient();
  const statusMap = useStoreAuditStatusMap();
  const { confirm, dialog } = useConfirm();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [kind, setKind] = useState("");
  // 审核页默认只看待审：它是**队列**，历史是次要视图
  const [status, setStatus] = useState("PENDING");
  const [current, setCurrent] = useState<StorePageAudit | null>(null);

  const q = { keyword, kind, status, page, size };
  const list = useQuery({ queryKey: ["store-audits", q], queryFn: () => api.listStoreAudits(q) });

  const decide = useMutation({
    mutationFn: (v: { auditNo: string; pass: boolean; reason?: string }) =>
      api.decideStoreAudit(v.auditNo, v.pass, v.reason),
    onSuccess: (a) => {
      qc.invalidateQueries({ queryKey: ["store-audits"] });
      setCurrent(null);
      notify.success(a.status === "PASSED" ? c.toastPassed : c.toastRejected);
    },
  });

  const canDecide = (a: StorePageAudit) => canAudit && a.status === "PENDING";
  const titleOf = (a: StorePageAudit) => `${a.merchantName} · ${kindLabel(a.kind, c)}`;
  // 说明里带上待审内容本身：从操作列直接点「通过」时，这是唯一看得到全文的地方
  const askPass = (a: StorePageAudit) => void confirm({
    title: c.passTitle, desc: `${titleOf(a)}：${a.display ?? a.content}`, confirmText: c.btnPass,
    action: () => decide.mutateAsync({ auditNo: a.auditNo, pass: true }),
  });
  const askReject = (a: StorePageAudit) => void confirm({
    title: c.rejectTitle, desc: titleOf(a), confirmText: c.btnReject,
    danger: true, requireReason: true, reasonHint: c.rejectPlaceholder,
    action: (reason) => decide.mutateAsync({ auditNo: a.auditNo, pass: false, reason }),
  });

  const auditColumns: Column<StorePageAudit>[] = [
    { header: c.colAuditNo, cell: (a) => a.auditNo, numeric: true, align: "start" },
    {
      header: c.colMerchant,
      // 门店名跟在商家名后面，不单开一列：多数商家只有一家店，那一列会常年空着
      cell: (a) => (
        <span>
          {a.merchantName}
          {a.storeName ? <span className="text-muted-foreground"> · {a.storeName}</span> : null}
        </span>
      ),
    },
    { header: c.colKind, cell: (a) => kindLabel(a.kind, c) },
    {
      header: c.colContent,
      width: "22rem",
      cell: (a) => <span className="line-clamp-1 text-muted-foreground">{a.display ?? a.content}</span>,
    },
    {
      header: c.colHits,
      // 把机器标它的**理由**摆出来。只给一个"疑似违规"标记，人审只能凭感觉判，
      // 同一类内容两个人会给两个结论。
      cell: (a) =>
        a.hits.length === 0 ? (
          <span className="text-muted-foreground">{c.none}</span>
        ) : (
          <span className="flex flex-wrap gap-1">
            {a.hits.map((h) => <Badge key={h} tone="warning">{h}</Badge>)}
          </span>
        ),
    },
    { header: c.colSubmittedAt, cell: (a) => fmtTime(a.submittedAt) },
    { header: c.colStatus, cell: (a) => <StoreAuditStatusBadge value={a.status} /> },
    {
      header: c.colActions,
      cell: (a) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(a)}>{c.actionView}</Button>
          {canDecide(a) && <Button size="sm" variant="ghost" onClick={() => askPass(a)}>{c.btnPass}</Button>}
          <RowActions actions={[canDecide(a) && { label: c.btnReject, danger: true, onSelect: () => askReject(a) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchAudit}>
        <FilterSelect aria-label={c.filterKind} value={kind} onChange={(v) => { setKind(v); setPage(1); }} options={KIND_OPTIONS(c)} allLabel={c.filterKindAll} />
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={auditColumns} rowKey={(a) => a.auditNo} empty={c.emptyAudit}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? titleOf(current) : ""}
        desc={current?.auditNo}
        footer={current && canDecide(current) ? (
          <>
            <Button variant="destructive" onClick={() => askReject(current)}>{c.btnReject}</Button>
            <Button onClick={() => askPass(current)}>{c.btnPass}</Button>
          </>
        ) : null}
      >
        {current && (
          <>
            <DrawerSection first title={c.fieldPending}>
              <Field label={kindLabel(current.kind, c)}>
                {current.kind === "SERVICE_AREA" ? (
                  /* 覆盖项审的是「这家店能不能做这一片」，所以给的是地名 + 判据提示，
                     而不是像公告那样把原文摆出来 —— 原文是 DISTRICT:330106，看不出任何东西 */
                  <div className="space-y-2">
                    <p className="font-medium">{current.display ?? current.content}</p>
                  </div>
                ) : current.kind === "BANNER" ? (
                  // 图片走 CDN，本地 mock 里是假的 URL：显示地址本身而不是加载失败的破图
                  <code className="break-all txt-caption text-muted-foreground">{current.content}</code>
                ) : (
                  <p className="whitespace-pre-wrap">{current.content}</p>
                )}
              </Field>
              <Field label={c.fieldHits}>
                {current.hits.length === 0 ? c.none : (
                  <span className="flex flex-wrap gap-1">
                    {current.hits.map((h) => <Badge key={h} tone="warning">{h}</Badge>)}
                  </span>
                )}
              </Field>
              <Field label={c.colSubmittedAt}>{fmtTime(current.submittedAt)}</Field>
            </DrawerSection>
            {current.reason && (
              <DrawerSection title={c.fieldRejectReason}>
                <p className="txt-body">{current.reason}</p>
              </DrawerSection>
            )}
          </>
        )}
      </Drawer>
      {dialog}
    </>
  );
}
