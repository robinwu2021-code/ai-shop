"use client";

// 操作审计日志：只读不可删（合规）。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { AuditLog } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import type { Column } from "@/components/ui/data-table";
import { FilterSelect } from "@/components/ui/filter-select";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { IamCopy } from "./copy";

/**
 * 把 before/after 两份 JSON 快照渲染成「字段: 旧值 → 新值」。
 * 两者有一个缺失就说明这条记录没有结构化对比（多数域仍只有 detail 文本）——
 * 显示 "—"，不拿 detail 拼一份假的结构化数据出来。
 */
function formatAuditChange(before?: string, after?: string): string {
  if (!before || !after) return "—";
  try {
    const b = JSON.parse(before) as Record<string, unknown>;
    const a = JSON.parse(after) as Record<string, unknown>;
    const keys = new Set([...Object.keys(b), ...Object.keys(a)]);
    return [...keys].map((k) => `${k}: ${JSON.stringify(b[k])} → ${JSON.stringify(a[k])}`).join("；");
  } catch {
    return "—";
  }
}

export function AuditTab({ c }: { c: IamCopy }) {
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [critical, setCritical] = useState("");
  const q = { keyword, critical, page, size };
  const logs = useQuery({ queryKey: ["audit-logs", q], queryFn: () => api.listAuditLogs(q) });

  const columns: Column<AuditLog>[] = [
    { header: c.colTime, cell: (l) => fmtTime(l.at) },
    { header: c.colOperator, cell: (l) => l.operator },
    { header: c.colAction, cell: (l) => l.action },
    { header: c.colTarget, cell: (l) => l.target },
    { header: c.colDetail, cell: (l) => l.detail, className: "whitespace-normal", width: "22rem" },
    { header: c.colCritical, cell: (l) => l.critical ? <Badge tone="danger">{c.critical}</Badge> : null },
    { header: c.colIp, cell: (l) => l.ip ?? "—" },
    { header: c.colClientType, cell: (l) => l.clientType ?? "—" },
    // before/after 只有员工与权限域少数动作有，其余为空——空就显示「—」，不拿 detail 凑数
    { header: c.colChange, cell: (l) => formatAuditChange(l.before, l.after), className: "whitespace-normal", width: "18rem" },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.auditNotice}</HelpNote>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchAudit}>
        <FilterSelect aria-label={c.filterCritical} value={critical} onChange={(v) => { setCritical(v); setPage(1); }}
          options={[{ value: "1", label: c.filterCriticalOnly }]} allLabel={c.filterCriticalAll} />
      </Toolbar>
      <PagedTable
        query={logs} page={page} size={size} onPage={setPage} onSize={setSize}
        columns={columns} rowKey={(l) => l.logNo} empty={c.emptyAudit}
      />
    </>
  );
}
