"use client";

// 快递单的两个写动作，各一个弹窗：换运单号、重放（重新订阅 / 重新换 token）。
// 轨迹抽屉只看不改；谁能点到这里由 express-tab 判（权限 + 非终态）。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { Shipment } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { FulfillmentCopy } from "./copy";

interface Props { c: FulfillmentCopy; shipment: Shipment; onClose: () => void; onDone: () => void }

export function WaybillDialog({ c, shipment, onClose, onDone }: Props) {
  const qc = useQueryClient();
  const [form, setForm] = useState({ waybillNo: shipment.waybillNo, reason: "" });
  const save = useMutation({
    mutationFn: () => api.updateWaybill({ shipmentNo: shipment.shipmentNo, ...form }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["shipments"] });
      notify.success(c.toastWaybillSaved);
      onDone();
    },
  });
  return (
    <FormDialog open title={c.actionEditWaybill} desc={shipment.shipmentNo} onClose={onClose}
      submitText={c.btnSaveWaybill} submitting={save.isPending} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="sh-waybill" required>{c.colWaybill}</Label>
        <Input id="sh-waybill" className="w-full" value={form.waybillNo}
          onChange={(e) => setForm((p) => ({ ...p, waybillNo: e.target.value }))} />
        <p className="txt-caption text-muted-foreground">{c.waybillHint}</p>
      </div>
      <div className="space-y-1">
        <Label>{c.fieldWaybillReason}</Label>
        <Textarea value={form.reason} onChange={(v) => setForm((p) => ({ ...p, reason: v }))}
          placeholder={c.waybillReasonPlaceholder} rows={2} />
      </div>
    </FormDialog>
  );
}

/** 重新订阅：可指定渠道；空 = 按路由链 */
export function ResubscribeDialog({ c, shipment, onClose, onDone }: Props) {
  const qc = useQueryClient();
  const [channel, setChannel] = useState("");
  // 只列订阅可用的渠道 —— 选一个不可用的只会再失败一次
  const channels = useQuery({ queryKey: ["logistics-channels"], queryFn: () => api.listLogisticsChannels() });
  const subscribable = (channels.data ?? []).filter((ch) =>
    ch.capabilities.some((cap) => cap.capability === "SUBSCRIBE" && cap.available));
  const replay = useMutation({
    mutationFn: () => api.replayShipment({ shipmentNo: shipment.shipmentNo, action: "SUBSCRIBE", channel: channel || undefined }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["shipments"] });
      notify.success(c.toastReplayAccepted);
      onDone();
    },
  });
  return (
    <FormDialog open title={c.btnReplaySubscribe} desc={shipment.shipmentNo} onClose={onClose}
      submitText={c.btnReplaySubscribe} submitting={replay.isPending} onSubmit={() => replay.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="sh-channel">{c.replayChannel}</Label>
        <Select id="sh-channel" className="w-full" value={channel} onChange={(e) => setChannel(e.target.value)}>
          <option value="">{c.replayChannelAuto}</option>
          {subscribable.map((ch) => <option key={ch.name} value={ch.name}>{ch.name}</option>)}
        </Select>
      </div>
    </FormDialog>
  );
}
