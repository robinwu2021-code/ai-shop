"use client";

// 某一家商家的准入数据：保证金、资金路径、收款额度、门店经营模式。
// 本文件只展示；每个写动作是一个弹窗或确认框（admission-dialogs / useConfirm）。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import type { DepositTxn, PayQuota, StoreMode } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ConfigCard } from "@/components/ui/config-card";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { DepositTxnDialog, PayQuotaDialog, depositTxnLabel } from "./admission-dialogs";
import type { MerchantsCopy as Copy } from "./copy";

/** 0 在这三个字段上是**「不限 / 免缴」**，不是「零元」——直接显示 0 会读成后者。 */
export const limitText = (minor: number, unlimited: string) => (minor === 0 ? unlimited : money(minor));

export function MerchantAdmission({ c, merchantNo, canEditPolicy, canEditMode }: {
  c: Copy; merchantNo: string; canEditPolicy: boolean; canEditMode: boolean;
}) {
  const txnLabel = depositTxnLabel(c);
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [quotaFor, setQuotaFor] = useState<PayQuota | null>(null);
  const [recording, setRecording] = useState(false);
  /*
   * 幂等键跟着**运营的这一次意图**走，不跟着每一次点击走。
   *
   * 第一版写成了 `requestNo: crypto.randomUUID()` 放在 mutationFn 里 ——
   * 那样每点一次都是新键，<b>双击照样记两笔</b>，幂等等于没做。
   *
   * 正确的粒度是「这一笔要记的流水」：第一次打开弹窗时生成，
   * 记成功之后才作废。所以键放在这里而不是弹窗里：超时后关掉弹窗重开，仍是同一个键。于是
   *   · 连点两下 → 同一个键 → 后端按已完成返回；
   *   · 网络超时后重试 → 同一个键 → 不会记两笔；
   *   · 真的要再记一笔 → 新键 → 正常记录。
   * 按商家分开存：换一家查是另一笔，不能沿用上一家没结果的键。
   */
  const [txnKeys, setTxnKeys] = useState<Record<string, string>>({});
  const openTxn = () => {
    setTxnKeys((p) => (p[merchantNo] ? p : { ...p, [merchantNo]: crypto.randomUUID() }));
    setRecording(true);
  };

  const deposit = useQuery({
    queryKey: ["deposit", merchantNo], queryFn: () => api.merchantDeposit(merchantNo),
  });
  const txns = useQuery({
    queryKey: ["deposit-txns", merchantNo], queryFn: () => api.depositTxns(merchantNo),
  });
  const modes = useQuery({
    queryKey: ["store-modes", merchantNo], queryFn: () => api.storeModes(merchantNo),
  });

  /*
   * 收款额度：**写接口 2026-05 就有了，读接口一直没有**，于是这个入口一直没敢挂 ——
   * 只让人往一个看不见当前值的框里填数，而填小了会把正常商家的货全拦下来。
   * 读接口补上（GET /ops/admission/pay-quotas/{merchantNo}）之后才有这一段。
   */
  const quotas = useQuery({
    queryKey: ["pay-quotas", merchantNo], queryFn: () => api.payQuotas(merchantNo),
  });

  /*
   * 资金路径与门店经营模式放在同一页，理由与「保证金/限额/限品类三样同页」一致：
   * 它们是**同一组决定**。
   *   funds_mode     钱先进谁的账户  ← 决定要不要给积分补差
   *   business_mode  谁是销售主体    ← 决定走哪条结算状态机、要不要进项票
   * 分开配的人只会漏配其中一半，而漏配不报错。
   */
  const profile = useQuery({
    queryKey: ["merchant-detail", merchantNo],
    queryFn: () => api.getMerchant(merchantNo),
  });
  const setFunds = useMutation({
    mutationFn: (fundsMode: "AGGREGATED" | "DIRECT") =>
      api.setFundsMode({ merchantNo, fundsMode }),
    onSuccess: () => {
      notify.success(c.fundsModeChanged);
      qc.invalidateQueries({ queryKey: ["merchant-detail", merchantNo] });
      qc.invalidateQueries({ queryKey: ["merchants"] });
    },
  });

  const setMode = useMutation({
    mutationFn: (v: { storeNo: string; businessMode: StoreMode["businessMode"] }) =>
      api.setStoreBusinessMode(v),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["store-modes", merchantNo] });
      notify.success(c.adToastModeChanged);
    },
  });

  const directFunds = profile.data?.fundsMode === "DIRECT";
  const askFunds = () => {
    const to = directFunds ? "AGGREGATED" : "DIRECT";
    void confirm({
      title: fill(c.fundsSwitchTitle, { to: to === "DIRECT" ? c.fundsDirect : c.fundsAggregated }), desc: merchantNo, danger: true,
      action: () => setFunds.mutateAsync(to),
    });
  };
  const askMode = (s: StoreMode, businessMode: "SELF_OPERATED" | "THIRD_PARTY") => void confirm({
    title: fill(c.adModeSwitchTitle, { store: s.storeName, to: businessMode === "SELF_OPERATED" ? c.adModeSelfOperated : c.adModeThirdParty }),
    desc: c.adModeSwitchDesc, danger: true,
    action: () => setMode.mutateAsync({ storeNo: s.storeNo, businessMode }),
  });

  const quotaColumns: Column<PayQuota>[] = [
    {
      header: c.adColPayAccount,
      cell: (q) => (q.storeNo ? q.storeNo : <span className="text-muted-foreground">{c.adEntityLevel}</span>),
    },
    { header: c.adColChannel, cell: (q) => q.payChannel ?? "—" },
    { header: c.adColApplyStatus, cell: (q) => q.applyStatus ?? "—" },
    {
      header: c.adColQuotaLimit,
      // **0 不是「额度为零」而是「没设过」**，直接显示 0 会读成前者，
      // 于是运营以为这家被限死了，去改一个本来就不生效的阈值
      cell: (q) => (q.limitMinor === 0
        ? <span className="text-muted-foreground">{c.adQuotaUnset}</span>
        : money(q.limitMinor)),
    },
    { header: c.adColQuotaUsed, cell: (q) => money(q.usedMinor) },
    ...(canEditPolicy ? [{
      header: c.adColAction,
      cell: (q: PayQuota) => <Button size="sm" variant="ghost" onClick={() => setQuotaFor(q)}>{c.adQuotaSet}</Button>,
    }] : []),
  ];

  const txnColumns: Column<DepositTxn>[] = [
    { header: c.adColTxnType, cell: (t) => txnLabel[t.txnType] },
    { header: c.adColAmount, cell: (t) => money(t.amountMinor), numeric: true },
    { header: c.adColBalanceAfter, cell: (t) => money(t.balanceAfterMinor), numeric: true },
    { header: c.adColReason, cell: (t) => t.reason ?? "—" },
    { header: c.adColOperator, cell: (t) => t.operator ?? "—" },
    { header: c.adColTime, cell: (t) => (t.createdAt ? fmtTime(t.createdAt) : "—") },
  ];

  const modeColumns: Column<StoreMode>[] = [
    { header: c.adColStore, cell: (s) => s.storeName },
    {
      header: c.adColMode,
      cell: (s) => (s.businessMode === "SELF_OPERATED"
        ? <Badge tone="warning">{c.adModeSelfOperated}</Badge>
        : s.businessMode === "THIRD_PARTY"
          ? <Badge tone="success">{c.adModeThirdParty}</Badge>
          : <Badge tone="muted">{c.adModeUnset}</Badge>),
    },
    { header: c.adColPayMerchant, cell: (s) => s.payMerchantNo ?? c.adNoPayAccount },
    {
      header: c.adColAction,
      cell: (s) => !canEditMode ? null : (
        <div className="flex gap-2">
          <Button
            size="sm" variant="ghost" disabled={s.businessMode === "SELF_OPERATED" || setMode.isPending}
            onClick={() => askMode(s, "SELF_OPERATED")}
          >
            {c.adSwitchSelfOperated}
          </Button>
          <Button
            size="sm" variant="ghost"
            // 没有收款号就切不了第三方：钱没处去。前端先禁掉，后端还有一道（70012）
            disabled={s.businessMode === "THIRD_PARTY" || !s.payMerchantNo || setMode.isPending}
            title={!s.payMerchantNo ? c.adNoPayAccountHint : undefined}
            onClick={() => askMode(s, "THIRD_PARTY")}
          >
            {c.adSwitchThirdParty}
          </Button>
        </div>
      ),
    },
  ];

  return (
    <>
      {deposit.data && (
        <ConfigCard title={fill(c.adDepositTitle, { no: merchantNo })}>
          <div className="grid grid-cols-4 gap-3">
            <Stat label={c.adPaid} value={money(deposit.data.paidMinor)} />
            <Stat label={c.adFrozen} value={money(deposit.data.frozenMinor)} />
            <Stat label={c.adAvailable} value={money(deposit.data.availableMinor)} />
            <Stat label={c.adRequired} value={limitText(deposit.data.requiredMinor, c.adFree)} />
          </div>
          <p className="txt-caption text-muted-foreground mt-2">
            {deposit.data.sufficient ? c.adSufficient : c.adInsufficient}
          </p>
          <div className="grid grid-cols-2 gap-3 mt-3">
            <Stat label={c.adColSingle} value={limitText(deposit.data.singleOrderLimitMinor, c.adUnlimited)} />
            <Stat label={c.adColDaily} value={limitText(deposit.data.dailyAmountLimitMinor, c.adUnlimited)} />
          </div>
          {/* 记押金流水（含扣划）后端判 merchant:admission:update；无此码只看余额 */}
          {canEditPolicy && <Button className="mt-4" onClick={openTxn}>{c.adAddTxn}</Button>}
        </ConfigCard>
      )}

      <div>
        <div className="mb-2 txt-strong">{c.adTxnTitle}</div>
        <DataTable columns={txnColumns} rows={txns.data ?? []} rowKey={(t) => t.txnNo} empty={c.adTxnEmpty}
                   loading={txns.isLoading} error={txns.error} onRetry={() => txns.refetch()} />
      </div>

      <div>
        <div className="mb-2 txt-strong">{c.fundsModeTitle}</div>
        <div className="flex items-center gap-3">
          <span className="txt-body">{!profile.data ? "—" : directFunds ? c.fundsDirect : c.fundsAggregated}</span>
          {canEditMode && profile.data && <Button size="sm" variant="outline" onClick={askFunds}>{c.fundsSwitch}</Button>}
        </div>
      </div>

      <div>
        <div className="mb-2 txt-strong">{c.adQuotaTitle}</div>
        <DataTable
          columns={quotaColumns}
          rows={quotas.data}
          loading={quotas.isPending}
          error={quotas.error}
          onRetry={() => quotas.refetch()}
          rowKey={(q) => q.storeNo || "__entity__"}
          /* 空 = 还没进过件。**不能写成「暂无额度」**：那句话会把人引去调额度 */
          empty={c.adQuotaNoAccount}
        />
      </div>

      <div>
        <div className="mb-2 txt-strong">{c.adModeTitle}</div>
        <DataTable columns={modeColumns} rows={modes.data ?? []} rowKey={(s) => s.storeNo} empty={c.adModeEmpty}
                   loading={modes.isLoading} error={modes.error} onRetry={() => modes.refetch()} />
      </div>

      {recording && txnKeys[merchantNo] && (
        <DepositTxnDialog
          c={c} merchantNo={merchantNo} requestNo={txnKeys[merchantNo]} onClose={() => setRecording(false)}
          // 下一笔是另一次意图，换新键
          onDone={() => { setRecording(false); setTxnKeys((p) => { const next = { ...p }; delete next[merchantNo]; return next; }); }}
        />
      )}
      {quotaFor && <PayQuotaDialog c={c} merchantNo={merchantNo} quota={quotaFor} onClose={() => setQuotaFor(null)} />}
      {dialog}
    </>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-card border p-3">
      <div className="txt-caption text-muted-foreground">{label}</div>
      <div className="txt-title">{value}</div>
    </div>
  );
}
