"use client";

// 内容位的新建 / 编辑：首页第一屏配什么，就在这里。
// 启停在列表那一列的开关上，编辑时不重复放；新建时要定初始状态，所以只有新建有这一项。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { ContentSlot, SlotKind } from "@/lib/types";
import { useSlotKindMap } from "@/components/status";
import { Button } from "@/components/ui/button";
import { Drawer, FieldGrid } from "@/components/ui/drawer";
import { HelpNote } from "@/components/ui/help-note";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";
import type { MarketingCopy } from "./copy";
import { toDatetimeLocal } from "./coupon-format";

/**
 * 货号用**逗号分隔的文本**收，而不是一个选货器：
 * 运营手里的清单本来就是从商品页复制出来的一串货号，先做能用的那一版；
 * 选货器要等商品检索组件（它同时被活动、专题、标准库要着）。
 */
interface Form {
  slotNo?: string;
  title: string;
  kind: SlotKind;
  sort: string;
  communityNos: string;
  goodsNos: string;
  onlineAt: string;
  offlineAt: string;
  enabled: boolean;
}

const EMPTY: Form = {
  title: "", kind: "HOME_FLOOR", sort: "0", communityNos: "", goodsNos: "",
  onlineAt: "", offlineAt: "", enabled: true,
};

const toForm = (x: ContentSlot): Form => ({
  slotNo: x.slotNo, title: x.title, kind: x.kind, sort: String(x.sort),
  communityNos: x.communityNos.join(", "), goodsNos: x.goodsNos.join(", "),
  onlineAt: toDatetimeLocal(Date.parse(x.onlineAt)), offlineAt: toDatetimeLocal(Date.parse(x.offlineAt)),
  enabled: x.enabled,
});

/** 逗号 / 空格 / 换行都当分隔符 —— 运营是从别处复制过来的，形状不由他决定。 */
const splitNos = (v: string) => v.split(/[,，\s]+/).map((x) => x.trim()).filter(Boolean);

/** `slot` 为 null 即新建 */
export function SlotFormDrawer({ c, slot, onClose }: { c: MarketingCopy; slot: ContentSlot | null; onClose: () => void }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const slotKindMap = useSlotKindMap();
  const [form, setForm] = useState<Form>(() => (slot ? toForm(slot) : EMPTY));
  const set = (patch: Partial<Form>) => setForm((p) => ({ ...p, ...patch }));

  const save = useMutation({
    mutationFn: (f: Form) =>
      api.saveContentSlot({
        slotNo: f.slotNo, title: f.title, kind: f.kind, sort: Number(f.sort) || 0,
        communityNos: splitNos(f.communityNos), goodsNos: splitNos(f.goodsNos),
        // datetime-local 是本地时间，后端收的是 ISO —— 不转的话上下线会差一个时区
        onlineAt: new Date(f.onlineAt).toISOString(),
        offlineAt: new Date(f.offlineAt).toISOString(),
        enabled: f.enabled,
      }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["slots"] });
      notify.success(c.toastSlotSaved);
      onClose();
    },
  });

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={slot ? fill(c.editSlotTitle, { title: form.title }) : c.newSlotTitle}
      desc={slot?.slotNo}
      footer={
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate(form)}>{c.save}</Button>
        </>
      }
    >
      <div className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="sl-title" required>{c.fieldSlotTitle}</Label>
          <Input id="sl-title" className="w-full" value={form.title}
            onChange={(e) => set({ title: e.target.value })} />
          <p className="txt-caption text-muted-foreground">{c.slotTitleHint}</p>
        </div>
        <FieldGrid>
          <div className="space-y-1">
            <Label htmlFor="sl-kind">{c.fieldSlotKind}</Label>
            <Select id="sl-kind" className="w-full" value={form.kind}
              onChange={(e) => set({ kind: e.target.value as SlotKind })}>
              {(Object.keys(slotKindMap) as SlotKind[]).map((k) => (
                <option key={k} value={k}>{slotKindMap[k].label}</option>
              ))}
            </Select>
          </div>
          <div className="space-y-1">
            <Label htmlFor="sl-sort">{c.fieldSlotSort}</Label>
            <Input id="sl-sort" className="w-full" value={form.sort}
              onChange={(e) => set({ sort: e.target.value })} />
          </div>
        </FieldGrid>
        {form.kind === "HOME_FLOOR" ? (
          <div className="space-y-1">
            <Label htmlFor="sl-goods" required>{c.fieldSlotGoods}</Label>
            <Textarea value={form.goodsNos}
              onChange={(v) => set({ goodsNos: v })}
              placeholder={c.slotGoodsPlaceholder} />
            <p className="txt-caption text-muted-foreground">{c.slotGoodsHint}</p>
          </div>
        ) : (
          // 说清楚而不是留一个能填却没人读的框：填了也不会有任何端展示它
          <HelpNote>{c.slotKindNoContent}</HelpNote>
        )}
        <div className="space-y-1">
          <Label htmlFor="sl-communities">{c.fieldSlotCommunities}</Label>
          <Input id="sl-communities" className="w-full" value={form.communityNos}
            onChange={(e) => set({ communityNos: e.target.value })}
            placeholder={c.slotCommunitiesPlaceholder} />
          <p className="txt-caption text-muted-foreground">{c.slotCommunitiesHint}</p>
        </div>
        <FieldGrid>
          <div className="space-y-1">
            <Label htmlFor="sl-online" required>{c.fieldSlotOnline}</Label>
            <Input id="sl-online" type="datetime-local" className="w-full" value={form.onlineAt}
              onChange={(e) => set({ onlineAt: e.target.value })} />
          </div>
          <div className="space-y-1">
            <Label htmlFor="sl-offline" required>{c.fieldSlotOffline}</Label>
            <Input id="sl-offline" type="datetime-local" className="w-full" value={form.offlineAt}
              onChange={(e) => set({ offlineAt: e.target.value })} />
          </div>
        </FieldGrid>
        {!slot && (
          <div className="space-y-1">
            <Label htmlFor="sl-enabled">{c.fieldSlotEnabled}</Label>
            <Switch checked={form.enabled} aria-label={c.fieldSlotEnabled} onChange={(v) => set({ enabled: v })} />
            <p className="txt-caption text-muted-foreground">{c.slotEnabledHint}</p>
          </div>
        )}
      </div>
    </Drawer>
  );
}
