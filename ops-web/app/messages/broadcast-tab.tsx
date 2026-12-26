"use client";

// 平台营销广播（触达推送中台 N6/N6b）。运营主动发起的群发：
// 圈人群 → **预估触达** → 定时下发。与「发送记录」里的事件触达（钱扣了/货到了）分开：
// 那是「系统必须告诉用户」，这是「平台想推给用户」，只发给装了 App 的人（opt-in）。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { fmtTime } from "@/lib/utils";
import { usePaging } from "@/lib/use-paging";
import type { NotifyPushTask } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { Label } from "@/components/ui/label";
import { HelpNote } from "@/components/ui/help-note";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import { notify } from "@/lib/notify";
import { useCan } from "@/lib/use-can";
import type { MessageCopy } from "./copy";

export function BroadcastTab({ c }: { c: MessageCopy }) {
  const qc = useQueryClient();
  const canWrite = useCan()("message:template:update");
  const [creating, setCreating] = useState(false);
  const { page, setPage, size, setSize } = usePaging();

  const tasks = useQuery({
    queryKey: ["push-tasks", page, size],
    queryFn: () => api.listPushTasks({ page, size }),
  });

  const audLabel: Record<string, string> = {
    ALL_APP_USER: c.bcAudUser, ALL_STAFF: c.bcAudStaff,
  };
  const statusBadge = (s: string) => {
    switch (s) {
      case "DONE": return <Badge tone="success">{c.bcStDone}</Badge>;
      case "RUNNING": return <Badge tone="warning">{c.bcStRunning}</Badge>;
      case "CANCELLED": return <Badge tone="muted">{c.bcStCancelled}</Badge>;
      default: return <Badge tone="info">{c.bcStQueued}</Badge>;
    }
  };

  const cancel = useMutation({
    mutationFn: (taskNo: string) => api.cancelPushTask(taskNo),
    onSuccess: () => {
      notify.success(c.bcCancelled);
      void qc.invalidateQueries({ queryKey: ["push-tasks"] });
    },
  });

  const { confirm, dialog } = useConfirm();
  const askCancel = (r: NotifyPushTask) => void confirm({
    title: fill(c.bcCancelTitle, { name: r.name }), danger: true, confirmText: c.bcCancelOk,
    action: () => cancel.mutateAsync(r.taskNo),
  });

  const cols: Column<NotifyPushTask>[] = [
    { header: c.bcName, cell: (r) => r.name },
    { header: c.bcColAudience, cell: (r) => audLabel[r.audienceType] ?? r.audienceType },
    { header: c.bcColStatus, cell: (r) => statusBadge(r.status) },
    // 实发/预估一列并列：预估是发起时的快照，实发是真结果，两个数一起看才知道覆盖率
    { header: c.bcColReach, cell: (r) => `${r.sentCount} / ${r.estimatedCount}` },
    { header: c.bcColSchedule, cell: (r) => r.scheduledAt ? fmtTime(r.scheduledAt) : c.bcSoon },
    {
      header: c.colActions,
      // 只有待发的能取消 —— 已在下发/完成的拦不住了
      cell: (r) => (
        <RowActions actions={[
          r.status === "QUEUED" && canWrite && { label: c.bcCancelOk, danger: true, onSelect: () => askCancel(r) },
        ]} />
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{c.bcNotice}</HelpNote>
      <Toolbar onAdd={() => setCreating(true)} addLabel={c.bcCreate} canAdd={canWrite} />
      <PagedTable
        query={tasks} page={page} size={size} onPage={setPage} onSize={setSize} loading={tasks.isLoading}
        columns={cols} rowKey={(r) => r.taskNo} empty={c.bcEmpty}
      />
      {creating && <CreateBroadcastDialog c={c} onClose={() => setCreating(false)} />}
      {dialog}
    </>
  );
}

/** 新建广播 + 实时预估触达。六项同属一次群发，一次提交。 */
function CreateBroadcastDialog({ c, onClose }: { c: MessageCopy; onClose: () => void }) {
  const qc = useQueryClient();
  const [name, setName] = useState("");
  const [audience, setAudience] = useState("ALL_APP_USER");
  const [title, setTitle] = useState("");
  const [body, setBody] = useState("");
  const [link, setLink] = useState("");
  const [scheduledAt, setScheduledAt] = useState("");

  // 预估随人群变，**发起前就看得到覆盖多少人**（后端 /ops/push-tasks/estimate）
  const est = useQuery({
    queryKey: ["push-task-estimate", audience],
    queryFn: () => api.estimatePushTask(audience),
  });

  const create = useMutation({
    mutationFn: () => api.createPushTask({
      name, audienceType: audience, title, body,
      link: link || undefined,
      // datetime-local 是本地时间，不带时区；转成 ISO 才是同一个时刻
      scheduledAt: scheduledAt ? new Date(scheduledAt).toISOString() : undefined,
    }),
    onSuccess: () => {
      notify.success(c.bcCreated);
      void qc.invalidateQueries({ queryKey: ["push-tasks"] });
      onClose();
    },
  });

  const ready = name.trim() && title.trim() && body.trim();

  return (
    <FormDialog open wide title={c.bcCreate} onClose={onClose} submitText={c.bcSubmit}
      submitting={create.isPending} disabled={!ready} onSubmit={() => create.mutate()}>
      <div className="grid gap-3 sm:grid-cols-2">
        <div className="space-y-1">
          <Label htmlFor="bc-name">{c.bcName}</Label>
          <Input id="bc-name" value={name} placeholder={c.bcNamePh}
                 onChange={(e) => setName(e.target.value)} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="bc-aud">{c.bcAudience}</Label>
          <Select id="bc-aud" value={audience} onChange={(e) => setAudience(e.target.value)}>
            <option value="ALL_APP_USER">{c.bcAudUser}</option>
            <option value="ALL_STAFF">{c.bcAudStaff}</option>
          </Select>
        </div>
      </div>
      <div className="space-y-1">
        <Label htmlFor="bc-title">{c.bcTitleField}</Label>
        <Input id="bc-title" value={title} onChange={(e) => setTitle(e.target.value)} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="bc-body">{c.bcBody}</Label>
        {/* Textarea 的 onChange 直接给值（本仓 README 约定），不是 event */}
        <Textarea id="bc-body" rows={2} value={body} onChange={(v) => setBody(v)} />
      </div>
      <div className="grid gap-3 sm:grid-cols-2">
        <div className="space-y-1">
          <Label htmlFor="bc-link">{c.bcLink}</Label>
          <Input id="bc-link" value={link} placeholder={c.bcLinkPh}
                 onChange={(e) => setLink(e.target.value)} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="bc-sched">{c.bcSchedule}</Label>
          <Input id="bc-sched" type="datetime-local" value={scheduledAt}
                 onChange={(e) => setScheduledAt(e.target.value)} />
        </div>
      </div>
      {/* 发起前就把覆盖面摆在按钮边上 —— 发之前先知道这一发有多大 */}
      <p className="txt-body text-muted-foreground">
        {est.isLoading ? c.bcEstimating
          : `${c.bcEstimatePrefix}${est.data?.count ?? 0}${c.bcEstimateSuffix}`}
      </p>
    </FormDialog>
  );
}
