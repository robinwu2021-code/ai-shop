"use client";

// 新建 / 编辑榜单。上下线在列表行上，不在这里。
//
// 最要紧的一条：`MANUAL` 与算出来的三类**校验路径完全不同**，
// 所以人工选品区只在 kind=MANUAL 时出现，而不是常驻然后保存时报错。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { Ranking, RankingKind } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Drawer, DrawerSection } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { ContentsCopy } from "./copy";

interface RankForm {
  rankNo?: string;
  name: string;
  kind: RankingKind;
  size: string;
  manualSkus: string[];
  enabled: boolean;
}

/** 榜单口径的展示名 */
export const rankKindLabels = (c: ContentsCopy): Record<RankingKind, string> => ({
  SALES: c.rkSales, RATING: c.rkRating, NEW: c.rkNew, MANUAL: c.rkManual,
});

/** `ranking` 为空 = 新建 */
export function RankDrawer({ c, ranking, onClose }: { c: ContentsCopy; ranking: Ranking | null; onClose: () => void }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const kindLabel = rankKindLabels(c);
  const [form, setForm] = useState<RankForm>(() => ranking
    ? { ...ranking, size: String(ranking.size), manualSkus: [...ranking.manualSkus] }
    : { name: "", kind: "SALES", size: "10", manualSkus: [], enabled: false });
  // 人工榜只能选在售商品：下拉里就不给下架的，与 mock 层的规则同向
  const onSaleSkus = useQuery({
    queryKey: ["skus", "onsale"],
    queryFn: () => api.listSkus({ status: "ON_SALE", size: 100 }),
    enabled: form.kind === "MANUAL",
  });

  const save = useMutation({
    mutationFn: () =>
      api.saveRanking({
        rankNo: form.rankNo,
        name: form.name,
        kind: form.kind,
        size: Number(form.size),
        manualSkus: form.manualSkus,
        enabled: form.enabled,
      }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["rankings"] }); notify.success(c.toastRankSaved); onClose(); },
  });

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={ranking ? fill(c.editRankTitle, { name: ranking.name }) : c.newRankTitle}
      width="w-[560px]"
      footer={
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate()}>{c.btnSaveRank}</Button>
        </>
      }
    >
      <DrawerSection first title={c.secRankBasic}>
        <div className="mb-3 space-y-1">
          <Label htmlFor="rk-name" required>{c.colRankName}</Label>
          <Input id="rk-name" className="w-full" value={form.name}
            onChange={(e) => setForm((p) => ({ ...p, name: e.target.value }))} />
        </div>
        <div className="mb-3 space-y-1">
          <Label htmlFor="rk-kind" required>{c.colRankKind}</Label>
          <Select id="rk-kind" className="w-full" value={form.kind}
            onChange={(e) => {
              // 切成算出来的榜就把人工选品清掉：留着保存会被拒，那是个只能靠报错发现的坑
              const kind = e.target.value as RankingKind;
              setForm((p) => ({ ...p, kind, manualSkus: kind === "MANUAL" ? p.manualSkus : [] }));
            }}>
            {(Object.keys(kindLabel) as RankingKind[]).map((k) => <option key={k} value={k}>{kindLabel[k]}</option>)}
          </Select>
          <p className="txt-caption text-muted-foreground">{c.kindHint}</p>
        </div>
        <div className="space-y-1">
          <Label htmlFor="rk-size" required>{c.colRankSize}</Label>
          <Input id="rk-size" className="w-full" value={form.size}
            onChange={(e) => setForm((p) => ({ ...p, size: e.target.value }))} />
        </div>
      </DrawerSection>

      {/* 人工选品区只在 MANUAL 时出现 —— 常驻然后保存时报错，是在骗人填一遍 */}
      {form.kind === "MANUAL" && (
        <DrawerSection title={c.secManualSkus}>
          <div className="space-y-2">
            {onSaleSkus.data?.records.map((s) => (
              <label key={s.skuNo} className="flex items-center gap-2">
                <Checkbox
                  checked={form.manualSkus.includes(s.skuNo)}
                  onChange={(v) => setForm((p) => ({
                    ...p,
                    manualSkus: v === true
                      ? [...p.manualSkus, s.skuNo]
                      : p.manualSkus.filter((x) => x !== s.skuNo),
                  }))}
                />
                <span className="txt-body">{s.title.zh}</span>
              </label>
            ))}
          </div>
          <p className="mt-3 txt-caption text-muted-foreground">
            {fill(c.manualSkusHint, { n: form.manualSkus.length, size: form.size })}
          </p>
        </DrawerSection>
      )}
    </Drawer>
  );
}
