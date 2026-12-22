"use client";

// 认证标管理（P-11.1.2）：决定「用户看到什么背书」。
// 与类目授权（authorize-tab，决定「能卖什么」）是两件事 —— 拿了标不等于扩了类目。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { MAX_MERCHANT_BREACH } from "@/lib/constants";
import type { Merchant } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { type Column } from "@/components/ui/data-table";
import { Toolbar } from "@/components/ui/toolbar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { PagedTable } from "@/components/ui/paged-table";
import type { MerchantsCopy } from "./copy";
import { useApprovedMerchants } from "./use-approved-merchants";

export function VerifyTab({ c, canGrant }: { c: MerchantsCopy; canGrant: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [keyword, setKeyword] = useState("");
  const { page, setPage, size, setSize } = usePaging();

  const list = useApprovedMerchants(keyword, page, size);
  const setVerified = useMutation({
    mutationFn: (v: { merchantNo: string; verified: boolean }) => api.setMerchantVerified(v.merchantNo, v.verified),
    onSuccess: (m) => {
      qc.invalidateQueries({ queryKey: ["merchants"] });
      notify.success(m.verified ? c.toastVerifyGranted : c.toastVerifyRevoked);
    },
  });

  const columns: Column<Merchant>[] = [
    { header: c.colNo, cell: (m) => m.merchantNo, numeric: true, align: "start" },
    { header: c.colName, cell: (m) => m.name },
    { header: c.colCommunity, cell: (m) => m.communityNos.join("、") },
    {
      header: c.colVerified,
      cell: (m) => (m.verified ? <Badge tone="success">{c.badgeVerified}</Badge> : <span className="text-muted-foreground">{c.badgeUnverified}</span>),
    },
    {
      header: c.colBreach,
      // 毁约次数达上限时标红：它是"这家能不能拿标"的唯一硬条件
      cell: (m) =>
        m.breachCount >= MAX_MERCHANT_BREACH
          ? <Badge tone="danger">{fill(c.breachTimes, { n: m.breachCount })}</Badge>
          : fill(c.breachTimes, { n: m.breachCount }),
      numeric: true,
    },
    {
      header: c.colActions,
      cell: (m) => {
        // 达上限的不给「授予」按钮：mock 层也会拒，但摆一个必然报错的按钮是在骗人点一次
        const blocked = !m.verified && m.breachCount >= MAX_MERCHANT_BREACH;
        if (!canGrant) return null;
        return (
          <Button size="sm" variant="ghost" disabled={blocked}
            onClick={() => void confirm({
              title: m.verified ? c.confirmRevokeTitle : c.confirmGrantTitle,
              desc: m.verified ? fill(c.confirmRevokeDesc, { name: m.name }) : fill(c.confirmGrantDesc, { name: m.name }),
              danger: m.verified,
              action: () => setVerified.mutateAsync({ merchantNo: m.merchantNo, verified: !m.verified }),
            })}>
            {m.verified ? c.actionRevokeVerify : c.actionGrantVerify}
          </Button>
        );
      },
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPlaceholder} />
      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(m) => m.merchantNo}
        empty={c.emptyApproved}
      />
      {dialog}
    </>
  );
}
