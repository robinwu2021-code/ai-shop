"use client";

// 商户成员详情里的「终端登录密码」：状态（是否已设、登录名、失败次数、锁定到期）· 设置 / 重设（解锁也用它）· 清除（必填原因）。
// 密码只在提交那一次出现：字段标 sensitive（不进本地草稿），提交后表单关闭、状态里不含密码。
import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { ActionForm } from "@/components/ui/action-form";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Skeleton } from "@/components/ui/misc";
import type { PayCenterApi } from "@/app/payment-center/_api/api";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { fmtTime } from "@/lib/utils";
import { reasonField, useRefresh, usePc } from "./shared";
import { P13_COPY } from "./p13-copy";

type Run = <R>(fn: () => Promise<R>, ok?: string) => Promise<R>;

export function StaffPasswordSection({ api, membershipNo, run }: { api: PayCenterApi; membershipNo: string; run: Run }) {
  const c = usePc();
  const m = useCopy(P13_COPY);
  const allow = useCan();
  const { confirm, dialog } = useConfirm();
  const refresh = useRefresh("merchant-members");
  const [open, setOpen] = React.useState(false);
  const q = useQuery({ queryKey: ["pay-center", "staff-password", api.source, membershipNo], queryFn: () => api.staffPasswords.get(membershipNo) });
  const canManage = allow("pay:terminal-staff:manage");
  const done = async () => { setOpen(false); await q.refetch(); await refresh(); };
  if (q.isPending) return <Skeleton className="h-10 w-full" />;
  const st = q.data;
  const rows: [string, string][] = [
    [m.spState, st?.set ? m.spSet : m.spNotSet],
    [m.spLoginName, st?.loginName ?? "—"],
    [m.spFailed, String(st?.failedCount ?? 0)],
    [m.spLocked, st?.lockedUntil ? fmtTime(st.lockedUntil) : "—"],
    [m.spSetBy, st?.setBy ?? "—"],
    [m.spSetAt, st?.passwordSetAt ? fmtTime(st.passwordSetAt) : "—"],
  ];
  return (
    <div className="space-y-3">
      <p className="txt-caption text-muted-foreground">{m.spNote}</p>
      <dl className="grid grid-cols-[8rem_1fr] gap-x-4 gap-y-2 txt-body">
        {rows.map(([k, v]) => <React.Fragment key={k}><dt className="text-muted-foreground">{k}</dt><dd className="break-all">{v}</dd></React.Fragment>)}
      </dl>
      {canManage && !open && (
        <div className="flex gap-2">
          <Button size="sm" variant="outline" onClick={() => setOpen(true)}>{st?.set ? m.spResetButton : m.spSetButton}</Button>
          {st?.set && (
            <Button size="sm" variant="ghost" onClick={() => void confirm({
              title: m.spClearTitle, desc: m.spClearDesc, danger: true, requireReason: true, reasonHint: c.reasonHint,
              action: async (reason) => { await run(() => api.staffPasswords.clear(membershipNo, reason)); await done(); },
            })}>{m.spClear}</Button>
          )}
        </div>
      )}
      {open && (
        <section className="space-y-3 rounded-card border border-border p-3" aria-label={m.spSetTitle}>
          <h4 className="txt-label">{m.spSetTitle}</h4>
          <Notice tone="warning">{m.spPasswordHelp}</Notice>
          <ActionForm notify={false} draft={null}
            fields={[
              { key: "loginName", label: m.spLoginName, maxLength: 64, help: m.spLoginHelp },
              { key: "password", label: m.spPassword, type: "password", required: true, maxLength: 64, sensitive: true, pattern: { re: "^[\\x21-\\x7E]{8,64}$", msg: m.spPasswordPattern } },
              reasonField(c),
            ]}
            initial={{ loginName: st?.loginName ?? "", password: "", reason: "" }}
            onSubmit={(v) => run(() => api.staffPasswords.set(membershipNo, { loginName: String(v.loginName ?? "").trim() || null, password: String(v.password), reason: String(v.reason) }))}
            onDone={() => void done()} />
        </section>
      )}
      {dialog}
    </div>
  );
}
