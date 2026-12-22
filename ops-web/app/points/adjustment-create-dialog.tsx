"use client";

import { useState } from "react";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { usePointsText } from "@/lib/points-i18n";

type Draft = { adjustmentNo: string; userNo: string; direction: "INCREASE" | "DECREASE"; points: number; reason: string };

/** 申请调账。提交失败时表单留在原地：用同样的内容重试，后端认得出是同一笔 */
export function AdjustmentCreateDialog({ target, pending, blocked, error, onClose, onSubmit }: {
  target: string; pending: boolean; blocked: boolean; error?: string; onClose: () => void; onSubmit: (value: Draft) => void;
}) {
  const { t } = usePointsText();
  const [f, setF] = useState({ no: "", user: "", direction: "INCREASE" as Draft["direction"], points: "", reason: "" });
  const [invalid, setInvalid] = useState("");
  const submit = () => {
    const adjustmentNo = f.no.trim(), userNo = f.user.trim(), points = Number(f.points), reason = f.reason.trim();
    if (!adjustmentNo || !userNo || !reason || !Number.isSafeInteger(points) || points <= 0) {
      setInvalid(t("请填写完整编号、正整数积分及非空原因。", "Enter complete identifiers, a positive integer amount and a reason.")); return;
    }
    setInvalid("");
    onSubmit({ adjustmentNo, userNo, direction: f.direction, points, reason });
  };
  return (
    <FormDialog open onClose={onClose} title={t("申请调账", "New adjustment")} desc={target} submitText={t("提交申请", "Submit request")}
      submitting={pending} disabled={blocked} onSubmit={submit}>
      <div className="space-y-1">
        <Label htmlFor="adj-no" required>{t("申请号（重试保留原号）", "Request number (retain for retry)")}</Label>
        <Input id="adj-no" maxLength={40} value={f.no} onChange={(e) => setF((x) => ({ ...x, no: e.target.value }))} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="adj-user" required>{t("会员编号", "Member number")}</Label>
        <Input id="adj-user" maxLength={40} value={f.user} onChange={(e) => setF((x) => ({ ...x, user: e.target.value }))} />
      </div>
      <div className="grid grid-cols-2 gap-3">
        <div className="space-y-1">
          <Label htmlFor="adj-dir">{t("方向", "Direction")}</Label>
          <Select id="adj-dir" className="w-full" value={f.direction} onChange={(e) => setF((x) => ({ ...x, direction: e.target.value as Draft["direction"] }))}>
            <option value="INCREASE">{t("调增", "Increase")}</option><option value="DECREASE">{t("调减", "Decrease")}</option>
          </Select>
        </div>
        <div className="space-y-1">
          <Label htmlFor="adj-points" required>{t("积分数量", "Points")}</Label>
          <Input id="adj-points" type="number" min={1} step={1} value={f.points} onChange={(e) => setF((x) => ({ ...x, points: e.target.value }))} />
        </div>
      </div>
      <div className="space-y-1">
        <Label htmlFor="adj-reason" required>{t("操作原因", "Reason")}</Label>
        <Input id="adj-reason" maxLength={1000} value={f.reason} onChange={(e) => setF((x) => ({ ...x, reason: e.target.value }))} />
      </div>
      {(invalid || error) && <Notice tone="warning">{invalid || error}</Notice>}
    </FormDialog>
  );
}
