"use client";

// 社区的行政区划归属（ADR-013 阶段一）—— **已接真后端** `/ops/regions/**`。
//
// 挂上之后「按区/按街道覆盖」才能命中这个社区：商家勾一个「西湖区」，
// 要能展开成该区下的全部社区。
//
// **逐级选，不加载整棵树**：四级共 44703 行、1.6 MB。挑一个街道只需沿
// 「省 → 市 → 区 → 街道」走四次、每次几十条；一次性拉全国的话，
// 每开一次抽屉都要传一遍，而其中 99.9% 用不到。
//
// 这里只管「改成哪一个」；清空归属是另一件事，在列表的「更多」里单独确认。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { Community, Region } from "@/lib/types";
import { Field } from "@/components/ui/drawer";
import { FormDialog } from "@/components/ui/form-dialog";
import { Notice } from "@/components/ui/notice";
import { RegionChooser } from "./region-chooser";
import type { CommunityCopy } from "./copy";

export function RegionPicker({ c, community, onClose }: {
  c: CommunityCopy; community: Community; onClose: () => void;
}) {
  const qc = useQueryClient();
  /** 选择器当前落在哪一级。null = 还没重新选过，此时不能保存 */
  const [leaf, setLeaf] = useState<Region | null>(null);

  const save = useMutation({
    mutationFn: (regionCode: string) => api.setCommunityRegion(community.communityNo, regionCode),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["communities"] });
      notify.success(c.regionSaved);
      onClose();
    },
  });

  return (
    <FormDialog open title={c.regionPickTitle} desc={`${community.name} · ${community.communityNo}`} onClose={onClose}
      submitText={c.regionSave} disabled={!leaf} submitting={save.isPending} onSubmit={() => leaf && save.mutate(leaf.regionCode)}>
      <Field className="mb-0" label={c.regionSectionNow}>
        {community.regionPath ?? <span className="text-muted-foreground">{c.regionUnset}</span>}
      </Field>
      {/* 未归属不是「配错了」，是还没配 —— 但它的后果要说清楚 */}
      {!community.regionCode && <Notice>{c.regionUnsetNote}</Notice>}
      <Field className="mb-0" label={c.regionSectionPick}>
        <RegionChooser c={c} value={community.regionCode} onChange={setLeaf} />
        <p className="mt-2 txt-caption text-muted-foreground">{c.regionSaveHint}</p>
      </Field>
    </FormDialog>
  );
}
