"use client";

// 名单申诉：黑名单列表 + 拉黑 + 申诉裁决，三件事各自一个载体。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import { notify } from "@/lib/notify";
import type { BlacklistEntry } from "@/lib/types";
import { useBlacklistAppealMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { type Column } from "@/components/ui/data-table";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, Field } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { PagedTable } from "@/components/ui/paged-table";
import { BlacklistAddDialog } from "./blacklist-add-dialog";
import { subjectLabels, subjectOptions } from "./subject";
import type { RiskCopy } from "./copy";

export function BlacklistTab({ c, canBlacklist }: { c: RiskCopy; canBlacklist: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const subjectLabel = subjectLabels(c);
  const appealMap = useBlacklistAppealMap();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [subjectType, setSubjectType] = useState("");
  const [activeOnly, setActiveOnly] = useState("");
  const [current, setCurrent] = useState<BlacklistEntry | null>(null);
  const [adding, setAdding] = useState(false);

  const blackQ = { keyword, subjectType, activeOnly, page, size };
  const blacks = useQuery({ queryKey: ["blacklists", blackQ], queryFn: () => api.listBlacklists(blackQ) });

  const invalidate = () => {
    qc.invalidateQueries({ queryKey: ["risk-events"] });
    qc.invalidateQueries({ queryKey: ["blacklists"] });
    qc.invalidateQueries({ queryKey: ["risk-rules"] });
  };
  const decide = useMutation({
    mutationFn: (v: { blackNo: string; accept: boolean; verdict: string }) => api.decideBlacklistAppeal(v.blackNo, v.accept, v.verdict),
    onSuccess: (b) => {
      invalidate(); setCurrent(null);
      notify.success(b.appealStatus === "UPHELD" ? c.toastAppealAccepted : c.toastAppealRejected);
    },
  });
  // 成立与驳回都要写说明：被拉黑者会看到这段话
  const ask = (b: BlacklistEntry, accept: boolean) => confirm({
    title: accept ? c.btnAcceptAppeal : c.btnRejectAppeal, desc: `${b.blackNo} · ${b.subject}`,
    danger: !accept, confirmText: accept ? c.actionAcceptAppeal : c.btnRejectAppeal,
    requireReason: true, reasonHint: c.appealVerdictPlaceholder,
    action: (verdict) => decide.mutateAsync({ blackNo: b.blackNo, accept, verdict }),
  });
  const canDecide = (b: BlacklistEntry) => b.appealStatus === "PENDING" && canBlacklist;

  // 工具条与空态指向同一个动作 —— 内联两份迟早会漂
  const openAdd = () => setAdding(true);

  const columns: Column<BlacklistEntry>[] = [
    { header: c.colBlackNo, cell: (b) => b.blackNo, numeric: true, align: "start" },
    { header: c.colSubject, cell: (b) => fill(c.subjectText, { kind: subjectLabel[b.subjectType], id: b.subject }) },
    { header: c.colReason, cell: (b) => b.reason, className: "whitespace-normal", width: "20rem" },
    { header: c.colUntil, cell: (b) => fmtTime(b.until) },
    { header: c.colAppeal, cell: (b) => <StatusBadge map={appealMap} value={b.appealStatus} /> },
    {
      header: c.colActive,
      cell: (b) => (b.active ? <Badge tone="danger">{c.yes}</Badge> : <span className="text-muted-foreground">{c.no}</span>),
    },
    {
      header: c.colActions,
      cell: (b) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(b)}>{c.actionView}</Button>
          {canDecide(b) && <Button size="sm" variant="ghost" onClick={() => void ask(b, true)}>{c.actionAcceptAppeal}</Button>}
          <RowActions actions={[canDecide(b) && { label: c.btnRejectAppeal, danger: true, onSelect: () => void ask(b, false) }]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">
        {c.blacklistNotice}
      </HelpNote>
      <Toolbar
        search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }}
        searchPlaceholder={c.searchBlacklist}
        onAdd={canBlacklist ? openAdd : undefined}
        addLabel={c.addLabel}
      >
        <FilterSelect aria-label={c.filterSubject} value={subjectType} onChange={(v) => { setSubjectType(v); setPage(1); }} options={subjectOptions(c)} allLabel={c.filterSubjectAll} />
        <FilterSelect aria-label={c.filterActive} value={activeOnly} onChange={(v) => { setActiveOnly(v); setPage(1); }}
          options={[{ value: "1", label: c.filterActiveOnly }]} allLabel={c.filterActiveAll} />
      </Toolbar>
      <PagedTable
        query={blacks}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={blacks.isLoading}
        columns={columns}
        rowKey={(b) => b.blackNo}
        empty={c.emptyBlacklist}
        emptyAction={canBlacklist ? <Button size="sm" onClick={openAdd}>{c.addLabel}</Button> : undefined}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.blackDetailTitle, { subject: current.subject }) : ""}
        desc={current?.blackNo}
        width="w-[560px]"
        footer={current && canDecide(current) ? (
          <>
            <Button variant="destructive" onClick={() => void ask(current, false)}>{c.btnRejectAppeal}</Button>
            <Button onClick={() => void ask(current, true)}>{c.actionAcceptAppeal}</Button>
          </>
        ) : null}
      >
        {current && (
          <div>
            <Field label={c.fieldBlackReason}>{current.reason}</Field>
            <Field label={c.colUntil}>{fmtTime(current.until)}</Field>
            <Field label={c.colAppeal}><StatusBadge map={appealMap} value={current.appealStatus} /></Field>
            <Field label={c.fieldAppealReason}><p className="whitespace-pre-wrap">{current.appealReason ?? "—"}</p></Field>
            {current.appealVerdict && <Field label={c.fieldAppealVerdict}>{current.appealVerdict}</Field>}
          </div>
        )}
      </Drawer>

      {adding && <BlacklistAddDialog c={c} onClose={() => setAdding(false)} onDone={() => { invalidate(); setAdding(false); }} />}
      {dialog}
    </>
  );
}
