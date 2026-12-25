"use client";

// 商家提报的两个决定，各一个弹窗：通过（选定挂哪个区划，当场建出社区）、驳回（写原因）。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { CommunityApply } from "@/lib/types";
import { Field } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Textarea } from "@/components/ui/textarea";
import { ApplyMap } from "./apply-map";
import { RegionChooser } from "./region-chooser";
import { RegionSuggest } from "./region-suggest";
import type { CommunityCopy } from "./copy";

interface DecideProps { c: CommunityCopy; apply: CommunityApply; onClose: () => void; onDone: () => void }

/**
 * 没带定位的要在裁决时喊出来：通过后聚落没有坐标，
 * withinRadius 对空坐标恒 false —— 买家用定位永远找不到它，
 * 而界面上它看起来完全正常。
 */
export function CoordsNotice({ c, apply }: { c: CommunityCopy; apply: CommunityApply }) {
  if (apply.status !== "PENDING" || apply.located) return null;
  if (apply.fallbackLatE6 == null) return <Notice tone="warning" className="mb-3">{c.apNoCoords}</Notice>;
  return (
    <Notice tone="info" className="mb-3">
      {c.apCoordsFallback}
      <span className="ml-1 font-mono">
        {(apply.fallbackLatE6 / 1e6).toFixed(6)}, {(apply.fallbackLngE6! / 1e6).toFixed(6)}
      </span>
    </Notice>
  );
}

export function ApplyApproveDialog({ c, apply, onClose, onDone }: DecideProps) {
  const qc = useQueryClient();
  // 默认带上商家填的区划：多数情况下它是对的，而空着会让人忘记挂
  const [regionCode, setRegionCode] = useState(apply.regionCode ?? "");
  const latE6 = apply.latE6 ?? apply.fallbackLatE6;
  const lngE6 = apply.lngE6 ?? apply.fallbackLngE6;

  const approve = useMutation({
    mutationFn: () => api.decideCommunityApply(apply.applyNo, true, { regionCode, reason: "" }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["communityApplies"] });
      // 通过会**当场建出一个社区**，社区列表必须跟着刷新
      qc.invalidateQueries({ queryKey: ["communities"] });
      notify.success(c.toastApplyApproved);
      onDone();
    },
  });

  return (
    <FormDialog open wide title={c.applyApproveTitle} desc={`${apply.name} · ${apply.merchantName}`} onClose={onClose}
      submitText={c.applyApproveConfirm} submitting={approve.isPending}
      // 后端要求挂到街道（9 位码）；留空时它会改用商家自己填的区划，等于没按这里选的来，所以没选到街道不给通过
      disabled={regionCode.length !== 9} onSubmit={() => approve.mutate()}>
      {/* 从列表直接点通过的人没看过详情，地址与查重提醒在这里也要有 */}
      <Field className="mb-0" label={c.colApplyAddress}>
        {apply.address || c.applyNoValue}
        <p className="mt-1 txt-caption text-muted-foreground">{c.applyDupHint}</p>
      </Field>
      <CoordsNotice c={c} apply={apply} />
      <div>
        <Label>{c.secApplyRegion}</Label>
        <div className="mt-2">
          {/* 落点核验 + 附近重名查重 —— 这两件事文字替代不了 */}
          <ApplyMap c={c} latE6={latE6} lngE6={lngE6} name={apply.name} />
          {/* 机器已经知道的事别让人再点四次：地址与坐标各推一条，点一下就填上 */}
          <RegionSuggest c={c} address={apply.address} latE6={latE6} lngE6={lngE6} onPick={setRegionCode} />
          {/* 逐级选而不是手敲国标码：330106003 与 330106004 只差一位，
              而填错的后果是这个社区在任何「按区覆盖」里都出不来。联调时我自己就填错过一次 */}
          <RegionChooser c={c} value={regionCode} onChange={(r) => setRegionCode(r?.regionCode ?? "")} />
          {/* 不挂区划，这个新社区在任何「按区覆盖」里都出不来，而界面上它看起来完全正常 */}
          <p className="mt-1 txt-caption text-muted-foreground">{c.applyRegionHint}</p>
        </div>
      </div>
    </FormDialog>
  );
}

export function ApplyRejectDialog({ c, apply, onClose, onDone }: DecideProps) {
  const qc = useQueryClient();
  const [reason, setReason] = useState("");
  const reject = useMutation({
    mutationFn: () => api.decideCommunityApply(apply.applyNo, false, { regionCode: apply.regionCode ?? "", reason }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["communityApplies"] });
      notify.success(c.toastApplyRejected);
      onDone();
    },
  });
  return (
    <FormDialog open danger title={c.applyRejectTitle} desc={`${apply.name} · ${apply.merchantName}`} onClose={onClose}
      submitText={c.applyRejectConfirm} submitting={reject.isPending}
      // 驳回必须写原因：它原样回给商家，不写的话他只会原样再提一次
      disabled={!reason.trim()} onSubmit={() => reject.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="ap-reason" required>{c.fieldApplyReason}</Label>
        <Textarea id="ap-reason" value={reason} onChange={setReason} rows={3} placeholder={c.applyReasonPlaceholder} />
        <p className="txt-caption text-muted-foreground">{c.applyReasonHint}</p>
      </div>
    </FormDialog>
  );
}
