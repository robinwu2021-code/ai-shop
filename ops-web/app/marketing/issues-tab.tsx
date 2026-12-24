"use client";

// 发放记录：每次发券一行，只查不改。平台发给单个人的、商家按人群批量发的都在；
// 领券中心自领和活动奖励不算「发放」，不在这里（与后端同一口径）。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money } from "@/lib/utils";
import type { OpsCouponIssue } from "@/lib/types";
import { type Column } from "@/components/ui/data-table";
import { TextFilter } from "@/components/ui/filter-select";
import { Notice } from "@/components/ui/notice";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { MarketingCopy } from "./copy";

/** 后端的「平台」主体号（PmtActivity.PLATFORM_ENTITY）：没有商家名，显示成「平台」 */
const PLATFORM_ENTITY = "PLATFORM";

/** 没登记译名的取值原样显示，不吞掉 */
const word = (c: MarketingCopy, key: string, raw: string) => (c as unknown as Record<string, string>)[key] ?? raw;

/** 发给谁：个人看说明；批量看受众项，标签和人群只有编号（名字属于商家自己，运营接口不下发） */
export function issueAudience(c: MarketingCopy, r: OpsCouponIssue): string {
  if (r.issueMode === "SINGLE_USER") return r.targetDesc || c.issueOneUser;
  if (!r.audiences.length) return r.segmentNo ? fill(c.issueAud_SEGMENT, { value: r.segmentNo }) : "—";
  return r.audiences.map(({ type, value }) => {
    const v = value ?? "";
    const known = type === "LEVEL" || type === "SOURCE" ? word(c, `issue${type}_${v}`, v) : v;
    return fill(word(c, `issueAud_${type}`, `${type} {value}`), { value: known });
  }).join(c.issueAudJoin);
}

export function IssuesTab({ c }: { c: MarketingCopy }) {
  const [entityNo, setEntityNo] = useState("");
  const [couponNo, setCouponNo] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const q = { entityNo: entityNo.trim() || undefined, couponNo: couponNo.trim() || undefined, page, size };
  const list = useQuery({ queryKey: ["coupon-issues", q], queryFn: () => api.listOpsCouponIssues(q) });
  const sub = (text: string) => <div className="txt-caption text-muted-foreground">{text}</div>;

  const columns: Column<OpsCouponIssue>[] = [
    { header: c.colIssueNo, cell: (r) => r.documentNo ?? "—", numeric: true, align: "start" },
    // 两个编号露出来：上面的筛选按完整编号查，从这里复制
    { header: c.colCoupon, cell: (r) => <>{r.title}{sub(r.couponNo)}</> },
    { header: c.colMerchant, cell: (r) => (r.entityNo === PLATFORM_ENTITY ? c.issuePlatform : <>{r.entityName ?? "—"}{sub(r.entityNo)}</>) },
    { header: c.colIssueMode, cell: (r) => word(c, `issueMode_${r.issueMode}`, r.issueMode) },
    { header: c.colTarget, cell: (r) => issueAudience(c, r) },
    { header: c.colIssuedPlanned, cell: (r) => `${r.issued} / ${r.planned}`, numeric: true },
    { header: c.colSkipped, cell: (r) => (r.skipped
      ? <>{r.skipped}{r.skipReasons.map((s) => <div key={s.reason} className="txt-caption text-muted-foreground">{word(c, `issueSkip_${s.reason}`, s.reason)} {s.count}</div>)}</>
      : 0), numeric: true },
    { header: c.colMaxExposure, cell: (r) => money(r.maxExposureAmount, r.currency ?? undefined), numeric: true },
    // 操作人必须留痕：客服也能发补偿券，出问题要能查到是谁发的
    { header: c.colOperator, cell: (r) => r.operatorNo },
    { header: c.colTime, cell: (r) => fmtTime(r.issuedAt) },
  ];

  return (
    <>
      <Notice className="mb-3">{c.issuesNotice}</Notice>
      <Toolbar>
        <TextFilter className="w-52" aria-label={c.issueFilterMerchant} placeholder={c.issueFilterMerchantPh}
          value={entityNo} onChange={(v) => { setEntityNo(v); setPage(1); }} />
        <TextFilter className="w-52" aria-label={c.issueFilterCoupon} placeholder={c.issueFilterCouponPh}
          value={couponNo} onChange={(v) => { setCouponNo(v); setPage(1); }} />
      </Toolbar>
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(r) => r.issueNo} empty={entityNo.trim() || couponNo.trim() ? c.emptyIssuesFiltered : c.emptyIssues}
      />
    </>
  );
}
