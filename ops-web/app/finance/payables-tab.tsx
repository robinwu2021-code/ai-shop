"use client";

// 自营应付账款 —— 接 `/ops/payables`。
//
// **这是今天唯一真能把钱付出去的路。** 第三方走分账，而分账网关是桩实现
// （见 PRD-商家资金到账与对账）。后端十个端点早已实现，而运营端此前一个入口都没有 ——
// 也就是说：平台今天付得出去的那条路，只能靠人直接调接口。
//
// 一整条：待对账 → 确认对账 → 收票（或标无票）→ 登记付款。
// ⚠️ **票到付款**是硬规则：没有核验过的进项票、也没标过无票供应商的，付不了。
// 这条闸在后端，界面要做的是**把原因说在前面**，而不是让人点下去吃一个报错。
import { toMajorText } from "@ai-shop/core/money";
import { useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { money } from "@/lib/utils";
import type { Settlement } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { IdCell } from "@/components/ui/misc";
import { RowActions } from "@/components/ui/dropdown-menu";
import { HelpNote } from "@/components/ui/help-note";
import { SectionHeader } from "@/components/ui/section-header";
import { exportCsv } from "@/lib/export-csv";
import type { BankFlowImportResult, PayoutBlockedRow, PayoutRow } from "@/lib/types";
import { SingleFieldDialog } from "./single-field-dialog";
import type { FinanceCopy } from "./copy";

/** 能不能登记付款。**与后端同一套判据** —— 两处不同就会出现「按钮亮着、点了报错」 */
function payBlockedReason(s: Settlement, c: FinanceCopy): string | null {
  if (s.status === "PENDING_RECON") return c.payNeedConfirm;
  if (s.status === "PAID") return c.payAlreadyPaid;
  if (s.invoiceStatus !== "VERIFIED" && s.invoiceStatus !== "NO_INVOICE") return c.payNeedInvoice;
  return null;
}

export function PayablesTab({ c, canEdit, canPay }: {
  c: FinanceCopy; canEdit: boolean; canPay: boolean;
}) {
  const qc = useQueryClient();
  const [status, setStatus] = useState<string>("");
  const { confirm, dialog } = useConfirm();
  const [paying, setPaying] = useState<Settlement | null>(null);

  const list = useQuery({
    queryKey: ["payables", status],
    queryFn: () => api.listPayables(status ? { status } : {}),
  });
  const refresh = () => qc.invalidateQueries({ queryKey: ["payables"] });

  const reconcile = useMutation({ mutationFn: api.confirmPayable, onSuccess: refresh });
  const noInvoice = useMutation({
    mutationFn: (no: string) => api.markNoInvoice(no, c.pyNoInvoiceReason),
    onSuccess: refresh,
  });
  const pay = useMutation({
    mutationFn: (v: { no: string; ref: string }) => api.payPayable(v.no, v.ref),
    onSuccess: () => { setPaying(null); refresh(); },
  });

  const subject = (r: Settlement) => `${r.documentNo ?? "—"} · ${r.merchantNo} · ${money(r.netMinor)}`;
  const askReconcile = (r: Settlement) => confirm({
    title: c.pyConfirm, desc: subject(r), confirmText: c.pyConfirm, action: () => reconcile.mutateAsync(r.settleNo),
  });
  // 标了无票就跳过「票到付款」那道闸，而无票的支出要平台自己承担税务代价
  const askNoInvoice = (r: Settlement) => confirm({
    title: c.pyNoInvoice, desc: subject(r), danger: true, confirmText: c.pyNoInvoice, action: () => noInvoice.mutateAsync(r.settleNo),
  });

  /*
   * 付款清单（P2）。**blocked 要留在页面上**，不能只弹个 toast ——
   * 财务处理完缺票/未对账/缺账户之后还要回来对照，一闪而过的提示帮不上忙。
   */
  const [blocked, setBlocked] = useState<PayoutBlockedRow[] | null>(null);
  const [exporting, setExporting] = useState(false);
  const [auditReferences, setAuditReferences] = useState<string[][]>([]);

  async function doExport() {
    setExporting(true);
    try {
      const vo = await api.payoutList();
      setBlocked(vo.blocked);
      // Keep only internal reference IDs for audit; plaintext bank accounts never enter component state.
      setAuditReferences(vo.rows.map((row) => row.settleNos));
      if (vo.rows.length) {
        /*
         * **明文账号只在这一刻存在**：从响应直接进 CSV，不落任何 state。
         * 上面的 setBlocked 只存被挡下的那些 —— 那里没有账号。
         */
        exportCsv<PayoutRow>(c.plFilename, [
          { header: c.plColEntity, value: (r) => `${r.merchantName}（${r.entityNo}）` },
          { header: c.plColAccountName, value: (r) => r.accountName },
          { header: c.plColAccount, value: (r) => r.accountNumber },
          { header: c.plColBank, value: (r) => r.bankName },
          { header: c.plColBranch, value: (r) => r.bankBranch },
          // 金额给纯数字，不带货币符号 —— 这份要导进网银
          { header: c.plColAmount, value: (r) => toMajorText(r.amountMinor) },
          { header: c.plColBills, value: (r) => r.billCount },
          { header: c.plColRemark, value: (r) => r.remark },
          { header: c.plColSettleNos, value: (r) => (r.settleDocumentNos ?? []).join(" ") },
        ], vo.rows);
      }
    } finally {
      setExporting(false);
    }
  }

  /*
   * 银行流水导入（P3）。**这是对账 B 侧的数据入口** —— 没有它，
   * 「银行到底有没有划出这笔」在系统里永远看不见，而出款对账会一直显示零差异。
   *
   * 放在付款清单旁边，是因为它们本来就是同一段工作的两头：
   * 导出清单 → 去网银付款 → 把流水传回来。
   */
  const fileRef = useRef<HTMLInputElement>(null);
  const [importing, setImporting] = useState(false);
  const [imported, setImported] = useState<BankFlowImportResult | null>(null);
  const [readError, setReadError] = useState(false);

  /** 网银导出的 CSV 常常不是 UTF-8。**先按 UTF-8 解，出替换字符就换 GBK 再解一次** */
  async function readText(file: File): Promise<string> {
    const buf = await file.arrayBuffer();
    const utf8 = new TextDecoder("utf-8").decode(buf);
    if (!utf8.includes("\uFFFD")) return utf8;
    return new TextDecoder("gbk").decode(buf);
  }

  async function doImport(file: File) {
    setImporting(true);
    setReadError(false);
    setImported(null);
    try {
      const text = await readText(file);
      setImported(await api.importBankFlows(file.name, text));
      // 流水进来之后对账轴的结论会变 —— 让那一屏下次打开时重新问
      qc.invalidateQueries({ queryKey: ["recon-axes"] });
    } catch {
      setReadError(true);
    } finally {
      setImporting(false);
    }
  }

  const rows = list.data ?? [];
  const pending = rows.filter((r) => r.status !== "PAID");
  const pendingAmount = pending.reduce((n, r) => n + r.netMinor, 0);

  const columns: Column<Settlement>[] = [
    {
      header: c.pyColBill,
      cell: (r) => (
        <div>
          <div className="font-mono txt-body">{r.documentNo ?? "—"}</div>
          <div className="txt-caption text-muted-foreground">{r.merchantNo} · {r.subOrderNo}</div>
        </div>
      ),
      width: "13rem",
    },
    { header: c.pyColNet, cell: (r) => money(r.netMinor), numeric: true, width: "7rem" },
    {
      header: c.pyColStatus,
      cell: (r) => (
        <Badge tone={r.status === "PAID" ? "default" : r.status === "CONFIRMED" ? "info" : "warning"}>
          {c[`payableStatus_${r.status}` as keyof FinanceCopy] ?? r.status}
        </Badge>
      ),
      width: "7rem",
    },
    {
      header: c.pyColInvoice,
      // 无票供应商用中性色不用危险色：它是**合法状态**，只是要被看见
      cell: (r) => (
        <Badge tone={r.invoiceStatus === "VERIFIED" ? "default"
          : r.invoiceStatus === "NO_INVOICE" ? "muted" : "warning"}>
          {c[`invoiceStatus_${r.invoiceStatus}` as keyof FinanceCopy] ?? r.invoiceStatus ?? "—"}
        </Badge>
      ),
      width: "8rem",
    },
    {
      header: c.pyColRef,
      cell: (r) => (r.paymentRef
        ? <span className="font-mono txt-caption">{r.paymentRef}</span>
        : <span className="text-muted-foreground">—</span>),
      width: "9rem",
    },
    {
      header: c.colActions,
      cell: (r) => {
        const blocked = payBlockedReason(r, c);
        return (
          <div className="flex items-center gap-2">
            {canEdit && r.status === "PENDING_RECON" && (
              <Button size="sm" variant="ghost" onClick={() => void askReconcile(r)}>{c.pyConfirm}</Button>
            )}
            {canPay && r.status !== "PAID" && (
              blocked
                // **把原因说在前面**，而不是给一个点了会报错的按钮
                ? <span className="txt-caption text-muted-foreground">{blocked}</span>
                : <Button size="sm" variant="ghost" onClick={() => setPaying(r)}>{c.pyPay}</Button>
            )}
            <RowActions actions={[canEdit && r.invoiceStatus === "PENDING_INVOICE"
              && { label: c.pyNoInvoice, danger: true, onSelect: () => void askNoInvoice(r) }]} />
          </div>
        );
      },
    },
  ];

  return (
    <>
      <SectionHeader title={c.pyTitle} summary={c.pySummary.replace("{n}", String(pending.length)).replace("{amount}", money(pendingAmount))} />
      <HelpNote className="mb-3">{c.pyNotice}</HelpNote>

      {canPay && (
        <div className="mb-3 flex flex-wrap items-center gap-2">
          <Button size="sm" disabled={exporting} onClick={doExport}>
            {exporting ? c.plExporting : c.plExport}
          </Button>
          {/*
            隐藏的 file input：点击由旁边那个按钮代发，它自己**永远聚焦不到** ——
            所以 tabIndex={-1}（键盘不该 Tab 到一个看不见的控件）、aria-hidden，
            并对焦点环那道闸显式豁免（给它加 focus-ring 是假合规：那个环没人看得见）。
          */}
          <input
            ref={fileRef} type="file" accept=".csv,text/csv" className="hidden"
            tabIndex={-1} aria-hidden="true" data-audit-skip
            onChange={(e) => {
              const f = e.target.files?.[0];
              // 清掉 value：同一个文件连传两次时 change 才会再触发
              e.target.value = "";
              if (f) void doImport(f);
            }}
          />
          <Button size="sm" variant="secondary" disabled={importing}
            onClick={() => fileRef.current?.click()}>
            {importing ? c.bfImporting : c.bfImport}
          </Button>
          <span className="txt-caption text-muted-foreground">{c.bfHint}</span>
          {blocked !== null && blocked.length === 0 && (
            <span className="txt-caption text-muted-foreground">{c.plNoRows}</span>
          )}
        </div>
      )}

      {!!auditReferences.length && <details className="mb-3 txt-caption"><summary>{c.internalSettlementNos}</summary>
        {auditReferences.map((references, index) => <div key={index}><IdCell value={references.join(" ")} /></div>)}
      </details>}
      {blocked !== null && blocked.length > 0 && (
        <HelpNote className="mb-3">
          <div className="txt-strong">{c.plBlockedTitle.replace("{n}", String(blocked.length))}</div>
          <div className="txt-caption text-muted-foreground">{c.plBlockedHint}</div>
          <ul className="mt-1.5">
            {blocked.map((b, i) => (
              <li key={`${b.entityNo}-${i}`} className="txt-caption">
                {c.plBlockedRow
                  .replace("{name}", b.merchantName)
                  .replace("{no}", b.entityNo)
                  .replace("{amount}", money(b.amountMinor))
                  .replace("{bills}", String(b.billCount))
                  .replace("{reason}", b.reason)}
              </li>
            ))}
          </ul>
        </HelpNote>
      )}

      {readError && <HelpNote className="mb-3">{c.bfReadError}</HelpNote>}

      {imported && (
        <HelpNote className="mb-3">
          {/*
            三个计数分开显示，不合成一句「成功 N 条」：
            入库的不用管、跳过的说明这份传过了（正常）、失败的要对着原文件看那几行。
          */}
          <div className="txt-strong">
            {imported.imported === 0 && imported.failed === 0 && imported.skipped > 0
              ? c.bfAllSkipped
              : c.bfResult
                .replace("{imported}", String(imported.imported))
                .replace("{skipped}", String(imported.skipped))
                .replace("{failed}", String(imported.failed))}
          </div>
          {imported.failures.length > 0 && (
            <>
              <div className="txt-caption text-muted-foreground">
                {c.bfFailTitle.replace("{n}", String(imported.failures.length))} · {c.bfFailHint}
              </div>
              <ul className="mt-1.5">
                {imported.failures.map((f, i) => (
                  <li key={`${f.line}-${i}`} className="txt-caption">
                    {c.bfFailRow.replace("{line}", String(f.line)).replace("{reason}", f.reason)}
                  </li>
                ))}
              </ul>
            </>
          )}
        </HelpNote>
      )}

      <div className="mb-3 flex gap-1.5">
        {["", "PENDING_RECON", "CONFIRMED", "PAID"].map((s) => (
          <button key={s || "all"} type="button" onClick={() => setStatus(s)}
            className={`focus-ring rounded-chip border px-2.5 py-1 txt-caption ${
              status === s ? "border-foreground bg-foreground text-background" : "border-border hover:bg-muted"
            }`}>
            {s ? (c[`payableStatus_${s}` as keyof FinanceCopy] ?? s) : c.all}
          </button>
        ))}
      </div>

      <DataTable
        columns={columns} rows={rows} loading={list.isLoading}
        error={list.error} onRetry={() => list.refetch()}
        rowKey={(r) => r.settleNo}
        empty={c.pyEmpty}
      />
      {/*
        网银流水号是必填。缺了它，之后对账差额永远说不清是
        「银行慢了」还是「有人点早了」—— 与提现表不给人工 PAID 入口同一条规矩。
      */}
      {paying && (
        <SingleFieldDialog title={c.pyPay} desc={subject(paying)} label={c.pyRefPlaceholder}
          submitText={c.pyPay} submitting={pay.isPending} onClose={() => setPaying(null)}
          onSubmit={(ref) => pay.mutate({ no: paying.settleNo, ref })} />
      )}
      {dialog}
    </>
  );
}
