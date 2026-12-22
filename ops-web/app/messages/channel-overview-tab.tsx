"use client";

// 四条通道的健康度一屏（TDD-运营端触达中心 §3.2）。
//
// **为什么保留 /messages 这个落点**：老书签与 nav 里的 href 都指着它，
// 删掉的话点进来是 404。而总览本身有价值 —— 「今天哪条通道在掉」一眼看完，
// 不必逐个 tab 点过去。
import { useState } from "react";
import { useRouter } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { NotifyChannelHealth, NotifyChannelRow } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { FormDialog } from "@/components/ui/form-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { HelpNote } from "@/components/ui/help-note";
import { Notice } from "@/components/ui/notice";
import { Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import type { MessageCopy } from "./copy";

/** 通道 → 该通道页的 tab key。总览行点进去就是它（D3）。 */
const TAB_OF: Record<string, string> = {
  SMS: "sms", MAIL: "mail", WXSUB: "wxsub", PUSH: "apppush",
};

export function ChannelOverviewTab({ c }: { c: MessageCopy }) {
  const router = useRouter();
  const health = useQuery({
    queryKey: ["notify-channels"],
    queryFn: () => api.listNotifyChannels(),
  });

  const label: Record<string, string> = {
    SMS: c.nlSms, MAIL: c.nlMail, WXSUB: c.nlWxsub, PUSH: c.nlPush,
  };

  const cols: Column<NotifyChannelHealth>[] = [
    { header: c.ovColChannel, cell: (r) => label[r.channel] ?? r.channel },
    {
      header: c.ovColState,
      cell: (r) => r.stub
        ? <Badge tone="warning">{c.chStub}</Badge>
        : <Badge tone="success">{c.chLive}</Badge>,
    },
    {
      header: c.ovColCred,
      // 缺哪一个直接点名：只说「凭据不全」的话，运维还要逐个去猜
      cell: (r) => {
        const missing = r.credentials.filter((x) => x.required && !x.present);
        return missing.length === 0
          ? <Badge tone="success">{c.ovCredOk}</Badge>
          : <div className="space-y-1">
              <Badge tone="danger">{c.chCredMissing}</Badge>
              <div className="txt-caption text-muted-foreground">
                {missing.map((x) => x.envVar).join(", ")}
              </div>
            </div>;
      },
    },
    // numeric：右对齐 + 等宽。这两列是计数，漏了 numeric 的话「0 / 12 / 1043」
    // 各自靠左起排，扫一眼看不出量级差 —— /dev/pages 在真实页面上量出来的
    { header: c.chTodaySent, cell: (r) => r.todaySent, numeric: true },
    {
      header: c.chTodayFailed,
      numeric: true,
      cell: (r) => r.todayFailed > 0
        ? <span className="font-medium text-destructive">{r.todayFailed}</span>
        : <span>{r.todayFailed}</span>,
    },
    {
      header: "",
      // D3：看到「App 推送 今日失败 2」要能直接点进去，
      // 而不是自己回左侧菜单里找那一条
      cell: (r) => (
        <Button variant="ghost" size="sm"
                onClick={() => router.push(`/messages?tab=${TAB_OF[r.channel] ?? "overview"}`)}>
          {c.ovOpen}
        </Button>
      ),
    },
  ];

  return (
    <div className="space-y-4">
      <DefaultLang c={c} />
      <HelpNote>{c.ovNotice}</HelpNote>
      <Card>
        <CardHeader><CardTitle>{c.ovTitle}</CardTitle></CardHeader>
        <CardContent>
          <DataTable columns={cols} rows={health.data ?? []} loading={health.isLoading}
                     error={health.error} onRetry={() => health.refetch()}
                     rowKey={(r) => r.channel} empty={c.nlEmpty} />
        </CardContent>
      </Card>

      <ChannelRegistryCard c={c} />
    </div>
  );
}

/**
 * 渠道注册表（触达推送中台 N2/N4）。与上面的四通道体检互补：那个答「这条通道能不能用」，
 * 这个答「平台登记了哪些渠道（含 FCM/APNs 与测试接入）、各自接入范围与开关」。
 *
 * <p><b>启停是软开关</b>：改 enabled 即时生效，不重启。INAPP 锁定不给关（站内信是事实记录）。
 */
function ChannelRegistryCard({ c }: { c: MessageCopy }) {
  const qc = useQueryClient();
  const canWrite = useCan()("message:template:update");
  const reg = useQuery({
    queryKey: ["notify-channel-registry"],
    queryFn: () => api.listChannelRegistry(),
  });
  const toggle = useMutation({
    mutationFn: (v: { channelNo: string; enabled: boolean }) =>
      api.setChannelEnabled(v.channelNo, v.enabled),
    onSuccess: () => {
      notify.success(c.chSaved);
      void qc.invalidateQueries({ queryKey: ["notify-channel-registry"] });
    },
  });

  /** 停一条渠道 = 它承接的通知从这一刻起都不再发，所以先确认 */
  const { confirm, dialog } = useConfirm();
  const askToggle = (r: NotifyChannelRow) => void confirm({
    title: fill(r.enabled ? c.crDisableTitle : c.crEnableTitle, { name: `${typeLabel[r.channelType] ?? r.channelType} · ${r.provider}` }),
    desc: r.enabled ? c.crDisableDesc : undefined,
    danger: r.enabled, confirmText: r.enabled ? c.crDisable : c.crEnable,
    action: () => toggle.mutateAsync({ channelNo: r.channelNo, enabled: !r.enabled }),
  });

  const typeLabel: Record<string, string> = {
    SMS: c.nlSms, MAIL: c.nlMail, WXSUB: c.nlWxsub, PUSH: c.nlPush, INAPP: c.channelInbox,
  };
  const scopeLabel: Record<string, string> = {
    PLATFORM: c.crScopePlatform, MERCHANT: c.crScopeMerchant, TEST: c.crScopeTest,
  };
  const statusBadge = (s: string) => {
    switch (s) {
      case "READY": return <Badge tone="success">{c.crStReady}</Badge>;
      case "STUB": return <Badge tone="warning">{c.crStStub}</Badge>;
      case "DISABLED": return <Badge tone="muted">{c.crStDisabled}</Badge>;
      case "DEGRADED": return <Badge tone="danger">{c.crStDegraded}</Badge>;
      default: return <Badge tone="danger">{c.crStUnconfigured}</Badge>;
    }
  };

  const cols: Column<NotifyChannelRow>[] = [
    { header: c.ovColChannel, cell: (r) => typeLabel[r.channelType] ?? r.channelType },
    { header: c.crColProvider, cell: (r) => <span className="txt-caption">{r.provider}</span> },
    { header: c.crColScope, cell: (r) => scopeLabel[r.scope] ?? r.scope },
    {
      header: c.crColStatus,
      // 缺凭证时直接点名要配哪个 env —— 只显示 UNCONFIGURED 的话运维还要去猜
      cell: (r) => (
        <div className="space-y-1">
          {statusBadge(r.status)}
          {r.missingCreds.length > 0 && (
            <div className="txt-caption text-muted-foreground">
              {c.crMissingPrefix}{r.missingCreds.join(", ")}
            </div>
          )}
        </div>
      ),
    },
    {
      header: c.crColSwitch,
      // INAPP 锁定：显示「不可关」而不是一个点了没反应的按钮
      cell: (r) => r.locked
        ? <Badge tone="muted">{c.crLocked}</Badge>
        : <Button variant="ghost" size="sm" disabled={!canWrite || toggle.isPending}
                  onClick={() => askToggle(r)}>
            {r.enabled ? c.crDisable : c.crEnable}
          </Button>,
    },
  ];

  return (
    <Card>
      <CardHeader><CardTitle>{c.crTitle}</CardTitle></CardHeader>
      <CardContent className="space-y-3">
        <HelpNote>{c.crNotice}</HelpNote>
        <DataTable columns={cols} rows={reg.data ?? []} loading={reg.isLoading}
                   error={reg.error} onRetry={() => reg.refetch()}
                   rowKey={(r) => r.channelNo} empty={c.crEmpty} />
        {dialog}
      </CardContent>
    </Card>
  );
}

/**
 * 平台默认语言。
 *
 * <p><b>放在总览而不是邮件页</b>：它是跨通道的系统设置，不是邮件的配置。
 * 放邮件页的话，以后推送/站内信也要多语言时，运营会去邮件页找一个不属于那里的开关。
 */
function DefaultLang({ c }: { c: MessageCopy }) {
  const canWrite = useCan()("message:template:update");
  const cfg = useQuery({ queryKey: ["notify-default-lang"], queryFn: () => api.getDefaultLang() });
  const [open, setOpen] = useState(false);
  if (!cfg.data) return null;
  return (
    <div className="flex items-center justify-end gap-2">
      <span className="txt-body text-muted-foreground">{c.ovLangLabel} · {cfg.data.lang || "—"}</span>
      {canWrite && <Button size="sm" variant="secondary" onClick={() => setOpen(true)}>{c.actionEdit}</Button>}
      {open && <DefaultLangDialog c={c} lang0={cfg.data.lang ?? ""} options={cfg.data.options ?? []} onClose={() => setOpen(false)} />}
    </div>
  );
}

function DefaultLangDialog({ c, lang0, options, onClose }:
  { c: MessageCopy; lang0: string; options: string[]; onClose: () => void }) {
  const qc = useQueryClient();
  const [lang, setLang] = useState(lang0);
  const save = useMutation({
    mutationFn: () => api.saveDefaultLang(lang),
    onSuccess: () => {
      notify.success(c.chSaved);
      void qc.invalidateQueries({ queryKey: ["notify-default-lang"] });
      onClose();
    },
  });
  return (
    <FormDialog open title={c.ovLangTitle} onClose={onClose} submitText={c.chSave}
      submitting={save.isPending} disabled={!lang} onSubmit={() => save.mutate()}>
      {/* 不说清楚的话，运营会以为这是「所有邮件都用这种语言」，然后疑惑为什么有人收到英文 */}
      <Notice tone="info">{c.ovLangHint}</Notice>
      <div className="space-y-1">
        <Label htmlFor="ov-lang" required>{c.ovLangLabel}</Label>
        <Select id="ov-lang" className="w-full" value={lang} onChange={(e) => setLang(e.target.value)}>
          {/* 可选值由后端下发 —— 端上硬编码一份的话，加语言时两边会不同步 */}
          {options.map((x) => <option key={x} value={x}>{x}</option>)}
        </Select>
      </div>
    </FormDialog>
  );
}
