"use client";

// 会员分层口径（原型 o02）：卡片上只看，改在弹窗里。挂在「触达健康度」tab 顶部，不另开菜单叶子：
// 它回答的是「商家那边的『沉睡 24 人』是怎么算出来的」，与触达是同一件事的上游。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { notify } from "@/lib/notify";
import { fmtTime } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import type { MemberLevelPolicy } from "@/lib/types";
import type { MembersCopy } from "./copy";

const KEY = ["ops-member-level-policy"];

export function LevelPolicyCard({ c }: { c: MembersCopy }) {
  // 改它要平台参数权限：口径一改，全平台所有商家的「沉睡」人数跟着变
  const canEdit = useCan()("system:param:update");
  const policy = useQuery({ queryKey: KEY, queryFn: () => api.getLevelPolicy() });
  const [editing, setEditing] = useState(false);
  const p = policy.data;
  const run = p?.lastRun;

  return (
    <Card>
      <CardHeader><CardTitle>{c.lvTitle}</CardTitle></CardHeader>
      <CardContent className="space-y-3">
        <div className="flex items-center justify-between gap-3">
          <span className="txt-body">
            {p ? fill(c.lvSummary, { s: p.sleepDays, l: p.loyalD90Orders, r: p.regularD90Orders }) : ""}
          </span>
          {canEdit && p && <Button size="sm" variant="outline" onClick={() => setEditing(true)}>{c.lvEdit}</Button>}
        </div>
        {p && (
          <p className="txt-caption text-muted-foreground">
            {run
              ? fill(c.lvLastRun, { t: fmtTime(run.at), n: run.changed, z: run.newlySleeping, ms: run.tookMs })
              : c.lvNeverRun}
          </p>
        )}
      </CardContent>
      {editing && p && <LevelPolicyDialog c={c} policy={p} onClose={() => setEditing(false)} />}
    </Card>
  );
}

/** 三个数互相约束（常客门槛须低于熟客），一起提交 */
function LevelPolicyDialog({ c, policy, onClose }: { c: MembersCopy; policy: MemberLevelPolicy; onClose: () => void }) {
  const qc = useQueryClient();
  const [form, setForm] = useState({
    sleepDays: String(policy.sleepDays),
    loyalD90Orders: String(policy.loyalD90Orders),
    regularD90Orders: String(policy.regularD90Orders),
  });
  const save = useMutation({
    mutationFn: () => {
      const v = {
        sleepDays: Number(form.sleepDays),
        loyalD90Orders: Number(form.loyalD90Orders),
        regularD90Orders: Number(form.regularD90Orders),
      };
      // 前端先挡一次，文案说清楚为什么 —— 后端同样会拒，但只回一个 400
      const ok = v.sleepDays >= 7 && v.sleepDays <= 365 && v.regularD90Orders >= 1
        && v.loyalD90Orders <= 99 && v.regularD90Orders < v.loyalD90Orders;
      return ok ? api.saveLevelPolicy(v) : Promise.reject(new Error(c.lvInvalid));
    },
    onSuccess: () => { qc.invalidateQueries({ queryKey: KEY }); notify.success(c.lvSaved); onClose(); },
  });
  return (
    <FormDialog open title={c.lvEdit} onClose={onClose} submitText={c.lvSave} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <Notice tone="warning">{c.lvHint}</Notice>
      <div className="space-y-1">
        <Label htmlFor="lv-sleep" required>{c.lvSleep}</Label>
        <Input id="lv-sleep" type="number" className="w-full" value={form.sleepDays}
          onChange={(e) => { const v = e.target.value; setForm((f) => ({ ...f, sleepDays: v })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="lv-loyal" required>{c.lvLoyal}</Label>
        <Input id="lv-loyal" type="number" className="w-full" value={form.loyalD90Orders}
          onChange={(e) => { const v = e.target.value; setForm((f) => ({ ...f, loyalD90Orders: v })); }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="lv-regular" required>{c.lvRegular}</Label>
        <Input id="lv-regular" type="number" className="w-full" value={form.regularD90Orders}
          onChange={(e) => { const v = e.target.value; setForm((f) => ({ ...f, regularD90Orders: v })); }} />
      </div>
    </FormDialog>
  );
}
