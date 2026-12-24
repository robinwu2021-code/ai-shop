"use client";

// 人工改订单状态：选目标状态 + 写原因，两项必须一起提交。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { ORDER_TRANSITIONS } from "@/lib/types";
import type { OrderException, OrderStatus } from "@/lib/types";
import { useOrderStatusMap } from "@/components/status";
import { FormDialog } from "@/components/ui/form-dialog";
import { Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { OrdersCopy } from "./copy";

export function InterveneDialog({ c, exception, onClose, onDone }: {
  c: OrdersCopy; exception: OrderException; onClose: () => void; onDone: () => void;
}) {
  const qc = useQueryClient();
  const statusMap = useOrderStatusMap();
  const { order } = exception;
  const [form, setForm] = useState<{ to: OrderStatus | ""; remark: string }>({ to: "", remark: "" });
  const intervene = useMutation({
    mutationFn: () => api.interveneOrder({ orderNo: order.orderNo, to: form.to as OrderStatus, remark: form.remark }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["order-exceptions"] });
      qc.invalidateQueries({ queryKey: ["orders"] });
      notify.success(c.toastIntervened);
      onDone();
    },
  });
  // 只列状态机允许的下一步：把不合法的选项摆出来再报错，是在骗运营点一次
  const nextStates = ORDER_TRANSITIONS[order.status];
  return (
    <FormDialog open title={c.interveneDialogTitle} desc={order.orderNo} onClose={onClose}
      submitText={c.actionIntervene} submitting={intervene.isPending}
      disabled={!form.to || !form.remark.trim()} onSubmit={() => intervene.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ex-to" required>{c.fieldTo}</Label>
        <Select id="ex-to" className="w-full" value={form.to}
          onChange={(e) => setForm((p) => ({ ...p, to: e.target.value as OrderStatus | "" }))}>
          <option value="">{c.toPick}</option>
          {nextStates.map((s) => <option key={s} value={s}>{statusMap[s].label}</option>)}
        </Select>
        <p className="txt-caption text-muted-foreground">{c.toHint}</p>
      </div>
      <div className="space-y-1">
        <Label htmlFor="ex-remark" required>{c.fieldRemark}</Label>
        <Textarea id="ex-remark" value={form.remark} onChange={(v) => setForm((p) => ({ ...p, remark: v }))}
          placeholder={c.remarkPlaceholder} rows={3} maxLength={35} />
      </div>
    </FormDialog>
  );
}
