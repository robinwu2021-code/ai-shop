"use client";

// 加入黑名单：四项必填，没有到期时间就不让提交 —— 无期限拉黑没有申诉出口。
import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { toDatetimeLocal } from "@/lib/utils";
import type { SubjectType } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { subjectOptions } from "./subject";
import type { RiskCopy } from "./copy";

/** 默认拉黑 90 天。从打开弹窗那一刻起算 —— 写死日期的话，过了那天默认值就提交不了 */
const DEFAULT_DAYS = 90;

export function BlacklistAddDialog({ c, onClose, onDone }: { c: RiskCopy; onClose: () => void; onDone: () => void }) {
  const [form, setForm] = useState(() => ({
    subjectType: "USER" as SubjectType, subject: "", reason: "", until: toDatetimeLocal(Date.now() + DEFAULT_DAYS * 86_400_000),
  }));
  const add = useMutation({
    mutationFn: () => api.addBlacklist({ ...form, until: new Date(form.until).toISOString() }),
    onSuccess: () => { notify.success(c.toastBlacklisted); onDone(); },
  });
  return (
    <FormDialog open title={c.addTitle} onClose={onClose} danger
      submitText={c.btnConfirmBlack} submitting={add.isPending}
      disabled={!form.subject.trim() || !form.reason.trim() || !(Date.parse(form.until) > Date.now())} onSubmit={() => add.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="bl-type">{c.fieldSubjectType}</Label>
        <Select id="bl-type" className="w-full" value={form.subjectType}
          onChange={(e) => setForm((p) => ({ ...p, subjectType: e.target.value as SubjectType }))}>
          {subjectOptions(c).map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </Select>
      </div>
      <div className="space-y-1">
        <Label htmlFor="bl-subject" required>{c.fieldSubject}</Label>
        <Input id="bl-subject" className="w-full" placeholder={c.subjectPlaceholder} value={form.subject}
          onChange={(e) => setForm((p) => ({ ...p, subject: e.target.value }))} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="bl-reason" required>{c.fieldBlackReason}</Label>
        <Textarea id="bl-reason" value={form.reason} onChange={(v) => setForm((p) => ({ ...p, reason: v }))}
          placeholder={c.blackReasonPlaceholder} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="bl-until" required>{c.fieldUntil}</Label>
        <Input id="bl-until" type="datetime-local" className="w-full" value={form.until}
          onChange={(e) => setForm((p) => ({ ...p, until: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.untilHint}</p>
      </div>
    </FormDialog>
  );
}
