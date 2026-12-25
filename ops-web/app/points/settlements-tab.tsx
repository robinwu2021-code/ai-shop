"use client";

// 门店积分结算：主表是账单。应收、退款准备、资金指令各是独立抽屉；每个写动作各有自己的弹窗。
import { minorToMajor } from "@ai-shop/core/money";
import { useEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, IS_MOCK } from "@/lib/api";
import type { PointsOperation, PointsStatementDraft, PointsStatementChange, PointsRevision, PointsReceivableRecovery, PointsRecovery, PointsRecoveryExecution, PointsReceivable } from "@/lib/types";
import { pointsCommand } from "@/lib/points-command";
import { usePointsText } from "@/lib/points-i18n";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable } from "@/components/ui/data-table";
import { Drawer, Field } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { CollectReceivableDialog, DraftStatementsDialog } from "./settlement-dialogs";
import { FundsLookupDrawer, RefundPreparationDrawer } from "./settlement-lookups";

type Command = { kind: "DRAFT"; value: PointsStatementDraft } | { kind: "STATEMENT"; value: PointsStatementChange } |
  { kind: "REVISE"; value: PointsRevision } | { kind: "RECEIVABLE"; value: PointsReceivableRecovery } | { kind: "EXECUTE"; value: PointsRecovery };
type Panel = "DRAFT" | "STATEMENT" | "RECEIVABLES" | "REFUND" | "FUNDS" | null;

export function PointsSettlementsTab({ canMake, canExecute, onBusyChange }: { canMake: boolean; canExecute: boolean; onBusyChange?: (busy: boolean) => void }) {
  const { locale, t } = usePointsText();
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const types = useQuery({ queryKey: ["points-types"], queryFn: () => api.pointsTypes() });
  const [filter, setFilter] = useState<{ typeCode: string; storeNo: string } | null>(null);
  const [statementAfter, setStatementAfter] = useState(0);
  const [receivableAfter, setReceivableAfter] = useState(0);
  const [panel, setPanel] = useState<Panel>(null);
  const [statementNo, setStatementNo] = useState("");
  const [debt, setDebt] = useState<PointsReceivable | null>(null);
  const statements = useQuery({ queryKey: ["points-statements", filter, statementAfter], queryFn: () => api.pointsStatements({ ...filter!, after: statementAfter, limit: 50 }), enabled: !!filter });
  const debts = useQuery({ queryKey: ["points-receivables", filter, receivableAfter], queryFn: () => api.pointsReceivables({ ...filter!, after: receivableAfter, limit: 50 }), enabled: !!filter && panel === "RECEIVABLES" });
  const type = types.data?.find((x) => x.typeCode === filter?.typeCode);
  const amount = (n: number) => type ? new Intl.NumberFormat(locale !== "zh" ? "en" : "zh-CN", { style: "currency", currency: type.currency }).format(minorToMajor(n, type.scale)) : String(n);
  const intents = useRef(new Map<string, { body: string; requestId: string }>());
  const save = useMutation<PointsOperation | PointsRecoveryExecution, Error, Command>({ mutationFn: (c) => {
    switch (c.kind) {
      case "DRAFT": return api.draftPointsStatements(c.value);
      case "STATEMENT": return api.changePointsStatement(c.value);
      case "REVISE": return api.revisePointsRefund(c.value);
      case "RECEIVABLE": return api.preparePointsReceivable(c.value);
      case "EXECUTE": return api.recoverPointsFunds(c.value);
    }
  }, onSuccess: () => {
    setPanel(null); setDebt(null);
    for (const key of ["points-statements", "points-receivables", "points-funds", "points-refund", "points-overview"]) void qc.invalidateQueries({ queryKey: [key] });
  } });
  useEffect(() => { onBusyChange?.(save.isPending); return () => onBusyChange?.(false); }, [save.isPending, onBusyChange]);

  /** 同样的内容重提沿用原 requestId：响应丢失后再点一次，后端认得出是同一笔 */
  function send(c: Command) {
    const body = JSON.stringify(c);
    const next = pointsCommand({ ...c, value: { ...c.value, requestId: "" } }, intents.current.get(body));
    intents.current.set(body, next.intent);
    return save.mutateAsync({ ...c, value: { ...c.value, requestId: next.command.requestId } } as Command);
  }
  // 失败由 save.error 显示在所在弹窗里
  const submit = (c: Command) => { void send(c).catch(() => {}); };
  const openPanel = (next: Panel) => { save.reset(); setDebt(null); setPanel(next); };
  const blocked = save.isPending || IS_MOCK;
  const statementState = (value: string) => ({DRAFT:t("待确认", "Draft"),CONFIRMED:t("已确认", "Confirmed"),DISPUTED:t("有争议", "Disputed"),PAID:t("已付款", "Paid"),PAYOUT_PREPARED:t("已准备付款", "Payout prepared")}[value] ?? t("状态待核实", "Status needs verification"));
  const target = filter ? `${type?.name ?? filter.typeCode} · ${filter.storeNo}` : "";

  const statement = statements.data?.rows.find((r) => r.snapshot.statementNo === statementNo)?.snapshot;
  const revision = statement?.revisions.at(-1);
  const change = (action: PointsStatementChange["action"], title: string) => confirm({
    title, desc: `${statement!.statementNo} · ${t("修订", "Revision")} ${revision!.number} · ${revision!.points.toLocaleString()} ${t("积分", "points")}`, requireReason: true, reasonHint: t("操作原因（写入审计）", "Reason (recorded in the audit log)"),
    action: (reason) => send({ kind: "STATEMENT", value: { requestId: "", ...filter!, statementNo: statement!.statementNo, revision: revision!.number, action, reason } }),
  });
  const actions = statement && revision ? [
    canMake && ["DRAFT", "DISPUTED"].includes(statement.state) && { action: "REDRAFT" as const, label: t("重算修订", "Redraft"), primary: false, off: false },
    canMake && statement.state === "DRAFT" && { action: "DISPUTE" as const, label: t("提交争议", "Dispute"), primary: false, off: false },
    canMake && statement.state === "DRAFT" && { action: "CONFIRM" as const, label: t("确认本组修订", "Confirm this revision"), primary: true, off: revision.points <= 0 },
    canExecute && statement.state === "CONFIRMED" && { action: "PREPARE_PAYOUT" as const, label: t("准备本组付款（同店抵销 R）", "Prepare payout (offset same-store R)"), primary: true, off: false },
  ].filter((x) => !!x) : [];

  return <div className="space-y-4">
    <Notice>{t("按门店核对每个原路由账单组。R 是应收，账单付款时只抵销同店债务。退款准备来自原交易事实；现金确认和恢复以支付系统证据为准。", "Review every original-route statement group by store. R is a receivable; statement payouts offset debts of the same store only. Refund preparations originate from source transactions. Cash confirmation and restoration require payment evidence.")}</Notice>
    {IS_MOCK && <Notice tone="warning">{t("演示没有真实门店、订单和银行数据；操作请连接隔离后端验证。", "The demo has no real stores, source orders or bank data. Verify operations with an isolated backend.")}</Notice>}
    <form className="flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); if (save.isPending) return; const d = new FormData(e.currentTarget); openPanel(null); setFilter({ typeCode: String(d.get("type")), storeNo: String(d.get("store")).trim() }); setStatementAfter(0); setReceivableAfter(0); }}>
      <label>{t("积分类型", "Points type")}<Select name="type" disabled={save.isPending} required>{types.data?.map((x) => <option key={x.typeCode} value={x.typeCode}>{x.name} · {x.typeCode} · {x.market}</option>)}</Select></label>
      <label>{t("门店编号", "Store ID")}<Input dir="auto" name="store" disabled={save.isPending} required maxLength={64} /></label><Button disabled={!types.data?.length || save.isPending} type="submit">{t("查询门店", "Search store")}</Button>
    </form>
    {filter && <div><p dir="auto" className="txt-title">{type?.name ?? t("积分名称未加载", "Points name unavailable")}</p><p dir="auto">{t("积分代码", "Points code")}: {filter.typeCode}</p><p dir="auto">{filter.storeNo} · {type?.currency}</p></div>}
    {types.error && <Notice tone="warning">{types.error.message}<Button onClick={() => void types.refetch()}>{t("重试", "Retry")}</Button></Notice>}
    {save.data && <Notice>{"status" in save.data ? `${save.data.reference} · ${save.data.status}` : `${t("操作已受理", "Operation accepted")} ${save.data.requestId} · ${save.data.reference}`}</Notice>}
    {filter && <>
      <div className="flex flex-wrap gap-2">{canMake && <Button onClick={() => openPanel("DRAFT")}>{t("生成账单", "Draft statements")}</Button>}<Button variant="outline" onClick={() => openPanel("RECEIVABLES")}>{t("门店应收", "Store receivables")}</Button><Button variant="outline" onClick={() => openPanel("REFUND")}>{t("退款准备查询", "Refund preparation")}</Button><Button variant="outline" onClick={() => openPanel("FUNDS")}>{t("资金指令查询", "Funds lookup")}</Button></div>
      <DataTable rows={statements.data?.rows} loading={statements.isPending} error={statements.error} onRetry={() => void statements.refetch()} rowKey={r => String(r.id)} empty={t("此门店暂无账单，请先为所选期间生成账单。", "No statements for this store. Draft statements for a period first.")} columns={[
        {header:t("账单编号", "Statement"), cell:r=>r.snapshot.statementNo},
        {header:t("状态", "Status"), cell:r=>statementState(r.snapshot.state)},
        {header:t("修订", "Revision"), cell:r=>r.snapshot.revisions.at(-1)?.number ?? "—"},
        {header:t("积分数量", "Points"), cell:r=>r.snapshot.revisions.at(-1)?.points.toLocaleString() ?? "—"},
        {header:t("开始时间", "From"), cell:r=>new Date(r.snapshot.period.fromMillis).toLocaleString()},
        {header:t("结束时间", "To"), cell:r=>new Date(r.snapshot.period.toMillis).toLocaleString()},
        {header:"",cell:r=><Button variant="ghost" disabled={save.isPending} onClick={()=>{setStatementNo(r.snapshot.statementNo);openPanel("STATEMENT");}}>{t("查看详情", "Details")}</Button>},
      ]}/>
      <div className="flex justify-end gap-2"><Button disabled={!statementAfter || statements.isFetching} onClick={()=>setStatementAfter(0)}>{t("首页", "First page")}</Button><Button disabled={!statements.data?.hasMore || statements.isFetching} onClick={()=>setStatementAfter(statements.data!.next)}>{t("下一页", "Next page")}</Button></div>

      <Drawer open={panel === "STATEMENT"} onOpenChange={(o) => { if (!o && !save.isPending) setPanel(null); }} title={statementNo} desc={target} width="w-[720px]"
        footer={actions.length > 0 && actions.map((a) => <Button key={a.action} variant={a.primary ? "default" : "outline"} disabled={blocked || a.off} onClick={() => void change(a.action, a.label)}>{a.label}</Button>)}>
        {save.error && <Notice tone="warning">{save.error.message}</Notice>}
        {statement && !revision && <Notice tone="warning">{t("账单修订信息缺失，请刷新后核对", "Statement revision unavailable; refresh to verify")}</Notice>}
        {statement && revision && <>
          <Field label={t("状态", "Status")}>{statementState(statement.state)}</Field>
          <Field label={t("当前修订", "Current revision")}>v{revision.number} · {revision.points.toLocaleString()} {t("积分", "points")}</Field>
          <Field label={t("路由组", "Route group")}>{statement.period.routeKey || "—"}</Field>
          <Field label={t("账期", "Period")}>{new Date(statement.period.fromMillis).toISOString()} → {new Date(statement.period.toMillis).toISOString()}</Field>
          {statement.disputeReason && <Field label={t("争议原因", "Dispute reason")}>{statement.disputeReason}</Field>}
          <details><summary>{t("原始头寸和历史修订", "Source positions and revision history")}</summary>{statement.revisions.map((r) => <div key={r.number} className="py-2"><p dir="auto">v{r.number} · {r.points} · {r.actor} · {r.reason}</p>{r.lines.map((l) => <p key={l.positionNo}>{l.positionNo} · v{l.sourceVersion} · {l.points}</p>)}</div>)}</details>
        </>}
      </Drawer>

      <Drawer open={panel === "RECEIVABLES"} onOpenChange={(o) => { if (!o && !save.isPending) setPanel(null); }} title={t("门店应收 R（不计入现金）", "Store receivables R (not cash)")} desc={target} width="w-[720px]">
        <DataTable rows={debts.data?.rows} loading={debts.isPending} error={debts.error} onRetry={() => void debts.refetch()} rowKey={(r) => String(r.id)} empty={t("此门店暂无应收，退款无法从原账户扣回时才会产生。", "No receivables for this store. They arise when a refund cannot be recovered from the original account.")} columns={[
          { header: t("应收编号", "Receivable"), cell: (r) => r.receivableNo },
          { header: t("状态", "Status"), cell: (r) => r.state },
          { header: t("未收", "Outstanding"), numeric: true, cell: (r) => amount(r.outstandingMinor) },
          { header: t("已锁定", "Locked"), numeric: true, cell: (r) => amount(r.lockedMinor) },
          { header: "", cell: (r) => canMake && r.outstandingMinor > r.lockedMinor ? <Button size="sm" variant="outline" disabled={blocked} onClick={() => { save.reset(); setDebt(r); }}>{t("准备补收", "Prepare collection")}</Button> : null },
        ]} />
        <div className="mt-3 flex justify-end gap-2"><Button variant="outline" disabled={!receivableAfter} onClick={() => setReceivableAfter(0)}>{t("首页", "First page")}</Button><Button variant="outline" disabled={!debts.data?.hasMore || debts.isFetching} onClick={() => setReceivableAfter(debts.data!.next)}>{t("下一页", "Next page")}</Button></div>
        {debt && <CollectReceivableDialog key={debt.receivableNo} target={target} debt={debt} pending={save.isPending} blocked={blocked} error={save.error?.message} onClose={() => setDebt(null)}
          onSubmit={(v) => submit({ kind: "RECEIVABLE", value: { requestId: "", ...filter, receivableNo: debt.receivableNo, expectedVersion: debt.version, ...v } })} />}
      </Drawer>

      {panel === "DRAFT" && canMake && <DraftStatementsDialog target={target} pending={save.isPending} blocked={blocked} error={save.error?.message} onClose={() => setPanel(null)}
        onSubmit={(v) => submit({ kind: "DRAFT", value: { requestId: "", ...filter, ...v } })} />}
      {panel === "REFUND" && <RefundPreparationDrawer scope={filter} target={target} pending={save.isPending} blocked={blocked} error={save.error?.message} amount={amount} onClose={() => setPanel(null)}
        onRevise={canMake ? (ref, d) => void confirm({ title: t("重新计算失败补收准备", "Revise failed collection preparation"), desc: `${ref.reference} · v${d.version}`, requireReason: true, reasonHint: t("操作原因（写入审计）", "Reason (recorded in the audit log)"),
          action: (reason) => send({ kind: "REVISE", value: { requestId: "", ...ref, expectedVersion: d.version, reason } }) }) : undefined} />}
      {panel === "FUNDS" && <FundsLookupDrawer scope={filter} target={target} pending={save.isPending} blocked={blocked} error={save.error?.message} amount={amount} onClose={() => setPanel(null)}
        onExecute={canExecute ? (ref, d) => void confirm({ title: t("执行或回查原指令", "Execute or resolve the original command"), desc: `${ref.operation} · ${ref.reference} · ${amount(d.cashMinor)}`, requireReason: true, reasonHint: t("操作原因（写入审计）", "Reason (recorded in the audit log)"),
          action: (reason) => send({ kind: "EXECUTE", value: { requestId: "", ...ref, expectedVersion: d.version, reason } }) }) : undefined} />}
    </>}
    {dialog}
  </div>;
}
