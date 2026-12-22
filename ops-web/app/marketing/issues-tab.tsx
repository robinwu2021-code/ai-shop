"use client";

// 发放记录：每次发券一行，只查不改。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { usePaging } from "@/lib/use-paging";
import { fmtTime, money } from "@/lib/utils";
import type { CouponIssue } from "@/lib/types";
import { type Column } from "@/components/ui/data-table";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { MarketingCopy } from "./copy";

export function IssuesTab({ c }: { c: MarketingCopy }) {
  const { t } = useI18n();
  const [keyword, setKeyword] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const q = { keyword, page, size };
  const list = useQuery({ queryKey: ["coupon-issues", q], queryFn: () => api.listCouponIssues(q) });

  const columns: Column<CouponIssue>[] = [
    { header: c.colIssueNo, cell: (r) => r.documentNo ?? "—", numeric: true, align: "start" },
    { header: c.colCoupon, cell: (r) => r.couponName },
    { header: c.colTarget, cell: (r) => `${t(`issueTarget.${r.target}`)} · ${r.targetDesc}` },
    { header: c.colCount, cell: (r) => r.count, numeric: true },
    { header: c.colAmount, cell: (r) => money(r.amount), numeric: true },
    // 操作人必须留痕：客服也能发补偿券，出问题要能查到是谁发的
    { header: c.colOperator, cell: (r) => r.operator },
    { header: c.colTime, cell: (r) => fmtTime(r.createdAt) },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchIssues} />
      <PagedTable
        query={list} page={page} size={size} onPage={setPage} onSize={setSize} loading={list.isLoading}
        columns={columns} rowKey={(r) => r.issueNo} empty={c.emptyIssues}
      />
    </>
  );
}
