"use client";

// 按原号回查的两个抽屉：退款准备、资金指令。各查一种单据，查到后至多一个后续动作。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { PointsFundsReference, PointsFundsView, PointsReference, PointsRefundView, PointsRecoveryOperation } from "@/lib/types";
import { usePointsText } from "@/lib/points-i18n";
import { Button } from "@/components/ui/button";
import { Drawer, Field } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";

type Scope = { typeCode: string; storeNo: string };
interface Props { scope: Scope; target: string; blocked: boolean; pending: boolean; error?: string; amount: (n: number) => string; onClose: () => void }

export function RefundPreparationDrawer({ scope, target, blocked, pending, error, amount, onClose, onRevise }: Props & {
  /** 没有权限时不传，按钮不出现 */
  onRevise?: (ref: PointsReference, data: PointsRefundView) => void;
}) {
  const { t } = usePointsText();
  const [no, setNo] = useState("");
  const [ref, setRef] = useState<PointsReference | null>(null);
  const q = useQuery({ queryKey: ["points-refund", ref], queryFn: () => api.pointsRefund(ref!), enabled: !!ref });
  const d = q.data;
  return (
    <Drawer open onOpenChange={(o) => { if (!o && !pending) onClose(); }} title={t("退款准备查询", "Refund preparation")} desc={target} width="w-[560px]"
      footer={d && onRevise && d.state === "COLLECTION_FAILED" && (
        <Button disabled={blocked} onClick={() => onRevise(ref!, d)}>{t("重新计算失败补收准备", "Revise failed collection preparation")}</Button>
      )}>
      <form className="mb-4 flex items-end gap-3" onSubmit={(e) => { e.preventDefault(); setRef({ ...scope, reference: no.trim() }); }}>
        <div className="space-y-1">
          <Label htmlFor="rp-no" required>{t("原准备号", "Original preparation ID")}</Label>
          <Input id="rp-no" name="reference" required value={no} onChange={(e) => setNo(e.target.value)} />
        </div>
        <Button type="submit" variant="outline" disabled={!no.trim()}>{t("查询", "Search")}</Button>
      </form>
      {q.isFetching && <p>{t("加载中…", "Loading…")}</p>}
      {(error || q.error) && <Notice tone="warning">{error ?? q.error!.message}</Notice>}
      {d && <>
        <Field label={t("准备号", "Preparation ID")}>{d.preparation.preparationNo} · v{d.version}</Field>
        <Field label={t("状态", "Status")}>{d.state}</Field>
        <Field label={t("关联子单号", "Sub-order number")}>{d.subOrderNo}</Field>
        <Field label={t("售后编号", "After-sale number")}>{d.afterSaleNo}</Field>
        <Field label={t("返还积分 / 回收待生效 / 回收可用", "Returned / reclaimed pending / reclaimed available")}>{d.preparation.returnedPoints} / {d.preparation.reclaimedPending} / {d.preparation.reclaimedAvailable}</Field>
        <Field label={t("现金扣减 / 现金应退 / 豁免积分", "Cash offset / cash refund due / waived points")}>{amount(d.preparation.cashOffsetMinor)} / {amount(d.preparation.netCashMinor)} / {d.preparation.waivedPoints}</Field>
      </>}
    </Drawer>
  );
}

const OPERATIONS: PointsRecoveryOperation[] = ["PAYOUT", "TRANSFER", "REFUND_COLLECTION", "REFUND_COMPENSATION"];
const RECOVERABLE = ["READY", "DISPATCHING", "UNKNOWN", "PREPARED", "COLLECTING", "COLLECTION_UNKNOWN", "COMPENSATION_REQUIRED", "COMPENSATING", "COMPENSATION_UNKNOWN"];

export function FundsLookupDrawer({ scope, target, blocked, pending, error, amount, onClose, onExecute }: Props & {
  onExecute?: (ref: PointsFundsReference, data: PointsFundsView) => void;
}) {
  const { t } = usePointsText();
  const [f, setF] = useState<{ operation: PointsRecoveryOperation; no: string }>({ operation: "PAYOUT", no: "" });
  const [ref, setRef] = useState<PointsFundsReference | null>(null);
  const q = useQuery({ queryKey: ["points-funds", ref], queryFn: () => api.pointsFunds(ref!), enabled: !!ref });
  const d = q.data;
  return (
    <Drawer open onOpenChange={(o) => { if (!o && !pending) onClose(); }} title={t("资金指令查询", "Funds lookup")} desc={target} width="w-[560px]"
      footer={d && onExecute && RECOVERABLE.includes(d.state) && (
        <Button disabled={blocked} onClick={() => onExecute(ref!, d)}>{t("执行或回查原指令", "Execute or resolve the original command")}</Button>
      )}>
      <form className="mb-4 flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); setRef({ ...scope, operation: f.operation, reference: f.no.trim() }); }}>
        <div className="space-y-1">
          <Label htmlFor="fl-op">{t("类型", "Operation")}</Label>
          <Select id="fl-op" name="operation" value={f.operation} onChange={(e) => setF((x) => ({ ...x, operation: e.target.value as PointsRecoveryOperation }))}>
            {OPERATIONS.map((o) => <option key={o}>{o}</option>)}
          </Select>
        </div>
        <div className="space-y-1">
          <Label htmlFor="fl-no" required>{t("原票号（退款使用原准备号）", "Original ticket (preparation ID for refunds)")}</Label>
          <Input id="fl-no" name="reference" required value={f.no} onChange={(e) => setF((x) => ({ ...x, no: e.target.value }))} />
        </div>
        <Button type="submit" variant="outline" disabled={!f.no.trim()}>{t("查询", "Search")}</Button>
      </form>
      {q.isFetching && <p>{t("加载中…", "Loading…")}</p>}
      {(error || q.error) && <Notice tone="warning">{error ?? q.error!.message}</Notice>}
      {d && <>
        <Field label={t("原票号", "Original ticket")}>{d.reference} · v{d.version}</Field>
        <Field label={t("状态", "Status")}>{d.state}</Field>
        <Field label={t("总额 / 抵销 / 现金", "Gross / offset / cash")}>{amount(d.grossMinor)} / {amount(d.offsetMinor)} / {amount(d.cashMinor)}</Field>
      </>}
    </Drawer>
  );
}
