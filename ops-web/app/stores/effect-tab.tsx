"use client";

// 获客效果：每家店的扫码 → 进店 → 首单漏斗。只读。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { usePaging } from "@/lib/use-paging";
import type { StoreAcquisition } from "@/lib/types";
import type { Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Progress } from "@/components/ui/progress";
import { Toolbar } from "@/components/ui/toolbar";
import type { StoresCopy as Copy } from "./copy";
import { SCAN_WINDOW_DAYS, scanWindow } from "./scan-window";

export function EffectTab({ c }: { c: Copy }) {
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");

  /*
   * 获客看板带时间区间。**不给区间不等于「有史以来」** ——
   * 累计值只会越来越大，判断不了这一轮投放有没有效果。
   * 取值放 state 里而不是每次渲染现算 Date.now()：现算的话每次渲染都是新的 queryKey，
   * react-query 会当成新查询一直重取。
   */
  const [acqDays, setAcqDays] = useState(SCAN_WINDOW_DAYS);
  const [acqTo] = useState(() => Date.now());
  const acqQ = { keyword, page, size, ...scanWindow(acqTo, acqDays) };
  const acq = useQuery({ queryKey: ["store-acq", acqQ], queryFn: () => api.listStoreAcquisition(acqQ) });

  const acqColumns: Column<StoreAcquisition>[] = [
    { header: c.colMerchant, cell: (r) => r.merchantName },
    // S1 一行一店：不给门店列的话，同一商家的几行长得一模一样
    { header: c.colStore, cell: (r) => r.storeName ?? r.storeNo },
    { header: c.colScan, cell: (r) => r.scan, numeric: true },
    // 人数与次数分开列：只给次数的话，一个人反复扫会被当成「很多人来过」
    { header: c.colScanUv, cell: (r) => r.scanUv, numeric: true },
    { header: c.colEnter, cell: (r) => r.enter, numeric: true },
    { header: c.colRegister, cell: (r) => r.register, numeric: true },
    { header: c.colFirstOrder, cell: (r) => r.firstOrder, numeric: true },
    {
      header: c.colConversion,
      width: "12rem",
      cell: (r) => (
        <div className="flex items-center gap-2">
          <Progress value={Math.round(r.convRate * 100)} total={100} showText={false} className="w-24" />
          <span className="tabular-nums text-muted-foreground">{(r.convRate * 100).toFixed(1)}%</span>
        </div>
      ),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchQrcode}>
        <FilterSelect
          aria-label={c.acqRange30}
          value={String(acqDays)}
          onChange={(v) => { setAcqDays(Number(v)); setPage(1); }}
          options={[
            { value: "7", label: c.acqRange7 },
            { value: "30", label: c.acqRange30 },
            { value: "90", label: c.acqRange90 },
          ]}
        />
      </Toolbar>
      <PagedTable
        query={acq} page={page} size={size} onPage={setPage} onSize={setSize} loading={acq.isLoading}
        columns={acqColumns} rowKey={(r) => r.storeNo} empty={c.emptyEffect}
      />
    </>
  );
}
