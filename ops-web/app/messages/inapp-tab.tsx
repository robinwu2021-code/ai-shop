"use client";

// 站内模板：核心表是消息模板。触达频控（14.1.4）**不单独成页** ——
// 单独一页会变成"配了没人看"的设置；它收在工具栏按钮打开的弹窗里，当前值写在表格上方。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { channelLabel } from "@/lib/notify-label";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { MsgTemplate, NotifyQuota } from "@/lib/types";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Switch } from "@/components/ui/switch";
import { Toolbar } from "@/components/ui/toolbar";
import type { MessageCopy } from "./copy";
import { TestSendDrawer } from "./test-send-drawer";

export function InappTab({ c, canEdit }: { c: MessageCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const [testOpen, setTestOpen] = useState(false);
  const [quotaOpen, setQuotaOpen] = useState(false);
  const templates = useQuery({ queryKey: ["msg-templates"], queryFn: () => api.listMsgTemplates({ size: 100 }) });
  const quota = useQuery({ queryKey: ["notify-quota"], queryFn: () => api.getNotifyQuota() });

  const toggle = useMutation({
    mutationFn: (v: { no: string; enabled: boolean }) => api.setTemplateEnabled(v.no, v.enabled),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["msg-templates"] }); notify.success(c.toastTemplateSaved); },
  });

  const columns: Column<MsgTemplate>[] = [
    { header: c.colTemplateNo, cell: (t) => t.templateNo, numeric: true, align: "start" },
    { header: c.colName, cell: (t) => t.name },
    {
      header: c.colChannel,
      /*
       * 用与发送记录同一个映射（lib/notify-label）。
       * 此前这里只认 SUBSCRIBE/PUSH/INBOX —— 那是 V20 建表注释里的旧叫法，
       * 而代码与种子用的是 SMS/MAIL/WXSUB/PUSH/INAPP：
       * **六条模板里五条的通道列是空白**，看着像数据坏了。
       */
      cell: (t) => channelLabel(t.channel, {
        sms: c.nlSms, mail: c.nlMail, wxsub: c.nlWxsub,
        push: c.nlPush, inapp: c.channelInbox,
      }),
    },
    /*
     * 语言列。V145 之后一个模板号每种语言一行 —— 不显示的话，
     * 这张表上会出现两条模板号、名称、渠道全都相同的行，只有正文不一样，
     * 而运营看不出那是「同一条的两个译本」还是「重复数据」。
     */
    { header: c.colLang, cell: (t) => t.lang ?? "—" },
    { header: c.colContent, cell: (t) => t.content, className: "whitespace-normal", width: "24rem" },
    { header: c.colSent30d, cell: (t) => t.sentCount, numeric: true },
    {
      header: c.colEnabled,
      cell: (t) => (
        <Switch checked={t.enabled} disabled={!canEdit} aria-label={fill(c.ariaEnable, { name: t.name })}
          onChange={(v) => toggle.mutate({ no: t.templateNo, enabled: v })} />
      ),
    },
  ];

  return (
    <>
      {!canEdit && <ReadOnlyNotice what={c.quotaReadOnlyWhat} perm="message:template:update" className="mb-3" />}
      {/*
        推送任务（群发）后端一条端点都没有。此前这里的表格在调 /ops/push-tasks ——
        mock 下一切正常，接真后端时这一页当场 404。
        摘掉表格、留一句说明：一个报错的页面比没有这个页面更糟，
        它让人以为功能坏了，而不是没做。立项前要保留的三条规则见触达能力矩阵 §7.2.1。
      */}
      <Notice tone="info" className="mb-3">{c.tasksNotBuilt}</Notice>
      <Toolbar>
        {quota.data && (
          <span className="txt-body text-muted-foreground">
            {fill(c.quotaSummary, { n: quota.data.dailyPerUser, h: quota.data.minIntervalHours })}
          </span>
        )}
        {canEdit && (
          <div className="ms-auto flex gap-2">
            {quota.data && <Button size="sm" variant="secondary" onClick={() => setQuotaOpen(true)}>{c.quotaTitle}</Button>}
            {/* D2：站内信的模拟发送后端一直就绪（/ops/notify-logs/test-inapp） */}
            <Button size="sm" onClick={() => setTestOpen(true)}>{c.tsOpen}</Button>
          </div>
        )}
      </Toolbar>
      <DataTable
        columns={columns} rows={templates.data?.records} loading={templates.isLoading}
        error={templates.error} onRetry={() => templates.refetch()}
        // 模板号不唯一（每种语言一行），只用它做 key 会撞车
        rowKey={(t) => `${t.templateNo}:${t.lang ?? ""}`}
        empty={c.emptyTemplates}
      />

      {quotaOpen && quota.data && <QuotaDialog c={c} quota={quota.data} onClose={() => setQuotaOpen(false)} />}
      <TestSendDrawer c={c} channel="INAPP" open={testOpen} onOpenChange={setTestOpen} onSent={() => undefined} />
    </>
  );
}

function QuotaDialog({ c, quota, onClose }: { c: MessageCopy; quota: NotifyQuota; onClose: () => void }) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ daily: String(quota.dailyPerUser), interval: String(quota.minIntervalHours) });
  const save = useMutation({
    mutationFn: () => api.saveNotifyQuota({ dailyPerUser: Number(form.daily), minIntervalHours: Number(form.interval) }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["notify-quota"] });
      notify.success(c.toastQuotaSaved);
      onClose();
    },
  });
  return (
    <FormDialog open title={c.quotaTitle} onClose={onClose} submitText={c.save} submitting={save.isPending}
      // 填 0 等于没有频控，界面上却看着像配了
      disabled={!(Number(form.daily) > 0 && Number(form.interval) > 0)}
      onSubmit={() => save.mutate()}>
      <Notice tone="warning">{c.quotaNotice}</Notice>
      <div className="space-y-1">
        <Label htmlFor="q-daily" required>{c.fieldDaily}</Label>
        <Input id="q-daily" className="w-full" value={form.daily}
          onChange={(e) => { const daily = e.target.value; setForm((p) => ({ ...p, daily })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="q-int" required>{c.fieldInterval}</Label>
        <Input id="q-int" className="w-full" value={form.interval}
          onChange={(e) => { const interval = e.target.value; setForm((p) => ({ ...p, interval })); }} />
      </div>
    </FormDialog>
  );
}
