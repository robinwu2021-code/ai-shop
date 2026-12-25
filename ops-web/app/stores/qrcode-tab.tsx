"use client";

// 门店码：发码、换码、登记印量、导出印刷。核心表：门店码 + mch_store_qrcode_print。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { exportCsv } from "@/lib/export-csv";
import { notify } from "@/lib/notify";
import { buildPrintSheetHtml } from "@/lib/store-print-sheet";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import type { StoreQrcode } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import type { Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { PagedTable } from "@/components/ui/paged-table";
import { Textarea } from "@/components/ui/textarea";
import { Toolbar } from "@/components/ui/toolbar";
import type { StoresCopy as Copy } from "./copy";
import { SCAN_WINDOW_DAYS, scanWindow } from "./scan-window";

export function QrcodeTab({ c, canExport }: { c: Copy; canExport: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [codeless, setCodeless] = useState(false);
  // 印刷量登记：哪一行正在登记（null = 弹窗关着）
  const [printFor, setPrintFor] = useState<StoreQrcode | null>(null);

  // 扫码数与获客效果的默认区间同一个口径 —— 两页给出不同的「扫码数」会当场引出
  // 「到底哪个对」，而两个都对，只是窗口不同
  const [to] = useState(() => Date.now());
  const qrcodeQ = { keyword, codeless, page, size, ...scanWindow(to, SCAN_WINDOW_DAYS) };
  const qrcodes = useQuery({ queryKey: ["store-qrcodes", qrcodeQ], queryFn: () => api.listStoreQrcodes(qrcodeQ) });

  const issue = useMutation({
    mutationFn: (r: StoreQrcode) =>
      api.issueStoreQrcode({ merchantNo: r.merchantNo, storeNo: r.storeNo }),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["store-qrcodes"] });
      notify.success(fill(c.issued, { code: r.storeCode }));
    },
  });

  const reissue = useMutation({
    mutationFn: (v: { store: StoreQrcode; reason: string }) =>
      api.reissueStoreQrcode({ merchantNo: v.store.merchantNo, storeNo: v.store.storeNo, reason: v.reason }),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["store-qrcodes"] });
      notify.success(fill(c.reissued, { code: r.storeCode }));
    },
  });

  /*
   * 换码：它让已经贴在店里的物料全部失效，代价在线下，而线上只是一次点击 ——
   * 要求写清楚原因，是让这一步慢下来的唯一办法。
   */
  const askReissue = (r: StoreQrcode) => void confirm({
    title: fill(c.reissueTitle, { store: r.storeName ?? r.storeNo }), desc: c.reissueWarn,
    confirmText: c.reissueConfirm, danger: true, requireReason: true, reasonHint: c.reissueReason,
    action: (reason) => reissue.mutateAsync({ store: r, reason }),
  });

  /*
   * 可印刷页。**CSV 装不下图** —— 而「导出」这个动作的用途就是把物料交给印刷，
   * 拿到五列文本还得再找人配图，等于没导。
   *
   * 另开一个窗口写一张打印页：没有码图的行显示「无码图」而不是留空，
   * 留空会被当成印刷失误，而真实原因是那家店还没发码。
   */
  const printSheet = async () => {
    const rows = await api.exportStoreQrcodes({ keyword, codeless, from: qrcodeQ.from, to: qrcodeQ.to });
    const w = window.open("", "_blank");
    if (!w) {
      /*
       * **拦截要说出来。** 静默 return 的表现是「点了没反应」——
       * 运营会以为这批店没有码图，而真正的原因是浏览器拦了弹窗。
       */
      notify.error(c.printSheetBlocked);
      return;
    }
    w.document.write(buildPrintSheetHtml(
      rows.map(({ row, imageBase64 }) => ({
        storeNo: row.storeNo,
        storeName: row.storeName,
        merchantName: row.merchantName,
        code: row.code,
        imageBase64,
      })),
      { title: c.printSheetTitle, empty: c.printSheetEmpty, noImage: c.printSheetNoImage },
    ));
    w.document.close();
  };

  const qrcodeColumns: Column<StoreQrcode>[] = [
    { header: c.colMerchantNo, cell: (r) => r.merchantNo, numeric: true, align: "start" },
    { header: c.colMerchant, cell: (r) => r.merchantName },
    { header: c.colCommunity, cell: (r) => r.communityName },
    // V298 一行一店：不给门店列的话，同一商家的几行长得一模一样
    { header: c.colStore, cell: (r) => r.storeName ?? r.storeNo },
    {
      header: c.colCode,
      // ★ null = 还没发过码，与「有码但没印」必须分开 —— 前者要发码，后者要催印
      cell: (r) => (r.code
        ? <code className="txt-caption">{r.code}</code>
        : <span className="text-[var(--warning)]">{c.codeUnset}</span>),
    },
    { header: c.colSize, cell: (r) => r.size },
    {
      header: c.colPrinted,
      numeric: true,
      // ★ null 是「还没人登记」，与「印了 0 张」必须分开显示 ——
      //   混成一个 0，运营就不知道该去催谁登记
      cell: (r) =>
        r.printed == null
          ? <span className="text-muted-foreground">{c.printedUnset}</span>
          : r.printed,
    },
    { header: fill(c.colScanCount, { n: SCAN_WINDOW_DAYS }), cell: (r) => r.scanCount, numeric: true },
    {
      header: c.colActions,
      cell: (r) =>
        canExport ? (
          <div className="flex items-center gap-2">
            {r.code == null ? (
              // 没码就先发码 —— 登记印量、导出印刷页在这一行上都还无从谈起
              <Button size="sm" variant="ghost" disabled={issue.isPending}
                      onClick={() => issue.mutate(r)}>
                {c.issueAction}
              </Button>
            ) : (
              <>
                <Button size="sm" variant="ghost" onClick={() => setPrintFor(r)}>
                  {c.printAction}
                </Button>
                {/* 换码让已印物料全部失效：危险动作收进「更多」，点了要写原因 */}
                <RowActions actions={[
                  { label: c.reissueAction, danger: true, onSelect: () => askReissue(r) },
                ]} />
              </>
            )}
          </div>
        ) : null,
    },
  ];

  return (
    <>
      <Toolbar
        search={keyword}
        onSearch={(v) => { setKeyword(v); setPage(1); }}
        searchPlaceholder={c.searchQrcode}
        onExport={canExport
          ? () =>
          exportCsv(
            c.exportSheet,
            [
              { header: c.colMerchantNo, value: (r: StoreQrcode) => r.merchantNo },
              { header: c.colMerchant, value: (r: StoreQrcode) => r.merchantName },
              { header: c.colCommunity, value: (r: StoreQrcode) => r.communityName },
              { header: c.colStore, value: (r: StoreQrcode) => r.storeName ?? r.storeNo },
              // 没码的行导出「待发码」而不是空白：空白会被当成漏填
              { header: c.colCode, value: (r: StoreQrcode) => r.code ?? c.codeUnset },
              { header: c.colSize, value: (r: StoreQrcode) => r.size },
            ],
            qrcodes.data?.records ?? [],
          )
          : undefined}
        exportLabel={c.exportLabel}
      >
        {/* 待发码是「要动手」的清单，不是一个可有可无的筛子 */}
        <FilterSelect
          aria-label={c.filterCodeless}
          value={codeless ? "1" : ""}
          onChange={(v) => { setCodeless(v === "1"); setPage(1); }}
          options={[{ value: "1", label: c.filterCodeless }]}
          allLabel={c.filterStatusAll}
        />
      </Toolbar>
      {canExport && (
        // 印刷页是**动作**不是筛子，所以不放进 Toolbar：
        // Toolbar 里的控件会被当成筛选项要求回显选中态（design-tokens 那道闸）
        <div className="mb-3 flex justify-end">
          <Button size="sm" variant="outline" onClick={() => void printSheet()}>
            {c.printSheet}
          </Button>
        </div>
      )}
      <PagedTable
        query={qrcodes} page={page} size={size} onPage={setPage} onSize={setSize} loading={qrcodes.isLoading}
        columns={qrcodeColumns}
        // ★ 一行一店之后 merchantNo 不再唯一：多门店商家会出现重复 key，
        //   React 把两行当成同一行合并，点「发码」作用在另一家店上且不报错
        rowKey={(r) => r.storeNo}
        empty={c.emptyQrcode}
      />
      {printFor && <PrintQtyDialog c={c} store={printFor} onClose={() => setPrintFor(null)} />}
      {dialog}
    </>
  );
}

/** 印刷量登记：线下事实，系统无从自动知道，只能人录 */
function PrintQtyDialog({ c, store, onClose }: { c: Copy; store: StoreQrcode; onClose: () => void }) {
  const qc = useQueryClient();
  const [qty, setQty] = useState("");
  const [paper, setPaper] = useState(store.size ?? "");
  const [remark, setRemark] = useState("");
  const record = useMutation({
    mutationFn: () =>
      api.recordQrcodePrint({
        merchantNo: store.merchantNo,
        storeNo: store.storeNo,
        qty: Number(qty),
        size: paper.trim() || undefined,
        remark: remark.trim() || undefined,
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["store-qrcodes"] });
      notify.success(c.printDone);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.printTitle} desc={`${store.merchantName} · ${store.storeName ?? store.storeNo} · ${store.code}`} onClose={onClose}
      submitText={c.printSubmit} submitting={record.isPending}
      // 空与 0 都不提交：0 既不是印了也不是冲减，后端也会拒
      disabled={!qty.trim() || Number(qty) === 0 || Number.isNaN(Number(qty))} onSubmit={() => record.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="print-qty" required>{c.printQty}</Label>
        <Input id="print-qty" value={qty} onChange={(e) => setQty(e.target.value)} placeholder="200" />
      </div>
      <div className="space-y-1">
        <Label htmlFor="print-size">{c.printSize}</Label>
        <Input id="print-size" value={paper} onChange={(e) => setPaper(e.target.value)} placeholder="10x10cm" />
      </div>
      <div className="space-y-1">
        <Label>{c.printRemark}</Label>
        <Textarea value={remark} onChange={setRemark} rows={2} />
      </div>
    </FormDialog>
  );
}
