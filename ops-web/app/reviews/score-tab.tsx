"use client";

// 评分参数：只有一份配置，没有列表。
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { fill } from "@/lib/use-copy";
import { SCORE_WEIGHT_TOTAL } from "@/lib/constants";
import { useEditableConfig } from "@/lib/use-editable-config";
import { notify } from "@/lib/notify";
import type { ScoreConfig } from "@/lib/types";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { ConfigCard } from "@/components/ui/config-card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { ReviewsCopy } from "./copy";

export function ScoreTab({ c, canEdit }: { c: ReviewsCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const score = useQuery({ queryKey: ["score-config"], queryFn: () => api.getScoreConfig() });
  const cfg: ScoreConfig | undefined = score.data;
  const { form: editing, set: setField, reset } = useEditableConfig(cfg, (d) => ({
    weightProduct: String(d.weightProduct),
    weightFulfill: String(d.weightFulfill),
    weightService: String(d.weightService),
    newMerchantProtectDays: String(d.newMerchantProtectDays),
    decayHalfLifeDays: String(d.decayHalfLifeDays),
  }));
  const weightSum = editing
    ? Number(editing.weightProduct) + Number(editing.weightFulfill) + Number(editing.weightService)
    : 0;

  const save = useMutation({
    mutationFn: () =>
      api.saveScoreConfig({
        weightProduct: Number(editing!.weightProduct),
        weightFulfill: Number(editing!.weightFulfill),
        weightService: Number(editing!.weightService),
        newMerchantProtectDays: Number(editing!.newMerchantProtectDays),
        decayHalfLifeDays: Number(editing!.decayHalfLifeDays),
      }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["score-config"] }); reset(); notify.success(c.toastScoreSaved); },
  });

  return (
    <ConfigCard
      title={c.scoreTitleCard}
      readOnly={!canEdit && (
          <ReadOnlyNotice what={c.scoreReadOnlyWhat} perm="review:score:update" note={c.scoreReadOnlyNote} className="mb-3" />
        )}
      notice={
        c.scoreNotice
      }
      onSave={() => save.mutate()}
      saving={save.isPending}
      canSave={canEdit}
      updatedAt={cfg?.updatedAt}
      updatedBy={cfg?.updatedBy}
    >
      {editing && (
        <>
            <div className="grid grid-cols-3 gap-3">
              {([
                ["weightProduct", c.weightProduct],
                ["weightFulfill", c.weightFulfill],
                ["weightService", c.weightService],
              ] as const).map(([k, label]) => (
                <div key={k} className="space-y-1">
                  <Label htmlFor={k} required>{label}</Label>
                  <Input
                    id={k} disabled={!canEdit} value={editing[k]}
                    onChange={(e) => setField(k, e.target.value)}
                  />
                </div>
              ))}
            </div>
            <p className={weightSum === SCORE_WEIGHT_TOTAL ? "txt-caption text-muted-foreground" : "txt-caption text-[var(--destructive)]"}>
              {fill(c.weightSum, { sum: weightSum, total: SCORE_WEIGHT_TOTAL })}
              {weightSum !== SCORE_WEIGHT_TOTAL && c.weightSumBad}
            </p>

            <div className="space-y-1">
              <Label htmlFor="protect" required>{c.fieldProtect}</Label>
              <Input
                id="protect" className="w-full" disabled={!canEdit} value={editing.newMerchantProtectDays}
                onChange={(e) => setField("newMerchantProtectDays", e.target.value)}
              />
              <p className="txt-caption text-muted-foreground">{c.protectHint}</p>
            </div>
            <div className="space-y-1">
              <Label htmlFor="decay" required>{c.fieldDecay}</Label>
              <Input
                id="decay" className="w-full" disabled={!canEdit} value={editing.decayHalfLifeDays}
                onChange={(e) => setField("decayHalfLifeDays", e.target.value)}
              />
              <p className="txt-caption text-muted-foreground">{c.decayHint}</p>
            </div>
        </>
      )}
    </ConfigCard>
  );
}
