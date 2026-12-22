"use client";

// 种草内容审核（矩阵 P-15.2.1）。
//
// 这一页有批量通过，所以最要紧的设计是**把风险内容挡在批量之外**：
// 命中风险词的行不给勾选框，全选也选不上它们。规则在 mock 层同样拦一遍
// （拒绝整批而不是静默跳过），两边同向。
//
// 详情抽屉只读；通过 / 驳回 / 下架各开一个弹窗（PostDecideDialog），一次只做一件事。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import type { Post, PostStatus } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { HelpNote } from "@/components/ui/help-note";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { RowActions } from "@/components/ui/dropdown-menu";
import { PagedTable } from "@/components/ui/paged-table";
import { PostDecideDialog, type PostDecision } from "./post-decide-dialog";
import type { ContentsCopy } from "./copy";

const usePostStatusMap = (c: ContentsCopy): StatusMap<PostStatus> => ({
  PENDING: { label: c.psPending, tone: "warning" },
  PASSED: { label: c.psPassed, tone: "success" },
  REJECTED: { label: c.psRejected, tone: "muted" },
  OFFLINE: { label: c.psOffline, tone: "muted" },
});

export function AuditTab({ c, canAudit }: { c: ContentsCopy; canAudit: boolean }) {
  const qc = useQueryClient();
  const statusMap = usePostStatusMap(c);
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const [hasRisk, setHasRisk] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [picked, setPicked] = useState<string[]>([]);
  const [current, setCurrent] = useState<Post | null>(null);
  const [deciding, setDeciding] = useState<{ post: Post; to: PostDecision } | null>(null);

  const q = { keyword, status, hasRisk, page, size };
  const list = useQuery({ queryKey: ["posts", q], queryFn: () => api.listPosts(q) });
  const rows = list.data?.records ?? [];

  // 可批量的行 = 待审 + **没命中风险词**。全选只覆盖这批
  const batchable = rows.filter((p) => p.status === "PENDING" && !p.riskHits.length);
  const allPicked = batchable.length > 0 && batchable.every((p) => picked.includes(p.postNo));

  const done = () => { qc.invalidateQueries({ queryKey: ["posts"] }); setPicked([]); };
  const batchPass = useMutation({
    mutationFn: () => api.batchPassPosts(picked),
    onSuccess: (r) => { done(); notify.success(fill(c.toastBatchPassed, { n: r.length })); },
  });

  /** 状态机里允许的下一步：待审 → 通过 / 驳回，已通过 → 下架，其余到头 */
  const can = (p: Post, to: PostDecision) =>
    canAudit && (to === "OFFLINE" ? p.status === "PASSED" : p.status === "PENDING");

  const columns: Column<Post>[] = [
    {
      header: (
        <Checkbox
          aria-label={c.selectAll}
          checked={allPicked ? true : picked.length ? "indeterminate" : false}
          disabled={!canAudit || !batchable.length}
          onChange={(v) => setPicked(v === true ? batchable.map((p) => p.postNo) : [])}
        />
      ),
      cell: (p) =>
        // 命中风险词的**根本不给勾选框** —— 让"能不能批量"在界面上就是可见的
        p.status === "PENDING" && !p.riskHits.length ? (
          <Checkbox
            aria-label={p.postNo}
            checked={picked.includes(p.postNo)}
            disabled={!canAudit}
            onChange={(v) => setPicked((prev) => (v === true ? [...prev, p.postNo] : prev.filter((x) => x !== p.postNo)))}
          />
        ) : <span className="text-muted-foreground">{c.none}</span>,
    },
    { header: c.colPostNo, cell: (p) => p.postNo, numeric: true, align: "start" },
    { header: c.colPostTitle, cell: (p) => p.title },
    { header: c.colAuthor, cell: (p) => `${p.authorName}（${p.authorType === "USER" ? c.authorUser : c.authorMerchant}）` },
    { header: c.colCommunity, cell: (p) => p.communityName },
    {
      header: c.colRisk,
      cell: (p) =>
        p.riskHits.length ? (
          <div className="flex flex-wrap gap-1">
            {p.riskHits.map((w) => <Badge key={w} tone="danger">{w}</Badge>)}
          </div>
        ) : <span className="text-muted-foreground">{c.noRisk}</span>,
    },
    { header: c.colPostStatus, cell: (p) => <StatusBadge map={statusMap} value={p.status} /> },
    { header: c.colCreatedAt, cell: (p) => fmtTime(p.createdAt) },
    {
      header: c.colActions,
      cell: (p) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(p)}>{c.actionView}</Button>
          {can(p, "PASSED") && <Button size="sm" variant="ghost" onClick={() => setDeciding({ post: p, to: "PASSED" })}>{c.actionPass}</Button>}
          <RowActions actions={[
            can(p, "REJECTED") && { label: c.actionReject, danger: true, onSelect: () => setDeciding({ post: p, to: "REJECTED" }) },
            can(p, "OFFLINE") && { label: c.actionOffline, danger: true, onSelect: () => setDeciding({ post: p, to: "OFFLINE" }) },
          ]} />
        </div>
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.auditNotice}</HelpNote>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPost}>
        <FilterSelect aria-label={c.filterPostStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }}
          options={statusMap} allLabel={c.filterPostStatusAll} />
        <FilterSelect aria-label={c.filterRisk} value={hasRisk} onChange={(v) => { setHasRisk(v); setPage(1); }}
          options={{ "1": { label: c.riskOnly, tone: "danger" }, "0": { label: c.riskNone, tone: "muted" } }}
          allLabel={c.filterRiskAll} />
      </Toolbar>

      {canAudit && (
        <div className="mb-3 flex items-center gap-3">
          <Button size="sm" disabled={!picked.length} loading={batchPass.isPending} onClick={() => batchPass.mutate()}>
            {fill(c.btnBatchPass, { n: picked.length })}
          </Button>
          <span className="txt-caption text-muted-foreground">{c.batchHint}</span>
        </div>
      )}

      <PagedTable
        query={list}
        page={page} size={size} onPage={setPage} onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(p) => p.postNo}
        empty={c.emptyPost}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current?.title ?? ""}
        desc={current ? statusMap[current.status].label : undefined}
        width="w-[560px]"
        footer={current && (can(current, "REJECTED") || can(current, "OFFLINE")) ? (
          <>
            {can(current, "OFFLINE") && <Button variant="destructive" onClick={() => setDeciding({ post: current, to: "OFFLINE" })}>{c.actionOffline}</Button>}
            {can(current, "REJECTED") && <Button variant="destructive" onClick={() => setDeciding({ post: current, to: "REJECTED" })}>{c.actionReject}</Button>}
            {can(current, "PASSED") && <Button onClick={() => setDeciding({ post: current, to: "PASSED" })}>{c.actionPass}</Button>}
          </>
        ) : null}
      >
        {current && (
          <div>
            <DrawerSection first title={c.secPostOverview}>
              <FieldGrid>
                <Field className="mb-3" label={c.colAuthor}>{current.authorName}</Field>
                <Field className="mb-3" label={c.colCommunity}>{current.communityName}</Field>
                <Field className="mb-3" label={c.colSku}>{current.skuNo ?? c.none}</Field>
                <Field className="mb-3" label={c.colLikes}>{current.likeCount}</Field>
              </FieldGrid>
            </DrawerSection>

            {current.riskHits.length > 0 && (
              <DrawerSection title={c.secRisk}>
                <div className="mb-2 flex flex-wrap gap-1">
                  {current.riskHits.map((w) => <Badge key={w} tone="danger">{w}</Badge>)}
                </div>
                <p className="txt-caption text-muted-foreground">{c.riskHint}</p>
              </DrawerSection>
            )}

            <DrawerSection title={c.secPostBody}>
              <p className="txt-body whitespace-pre-wrap">{current.content}</p>
            </DrawerSection>

            {current.auditRemark && (
              <DrawerSection title={c.secPostRemark}>
                <p className="txt-body whitespace-pre-wrap">{current.auditRemark}</p>
              </DrawerSection>
            )}
          </div>
        )}
      </Drawer>

      {deciding && (
        <PostDecideDialog c={c} post={deciding.post} to={deciding.to} onClose={() => setDeciding(null)}
          onDone={() => { done(); setDeciding(null); setCurrent(null); }} />
      )}
    </>
  );
}
