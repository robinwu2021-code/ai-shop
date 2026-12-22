"use client";

// 新增 / 编辑素材。上下架不在这里 —— 那是列表行上的开关。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import type { Material, MaterialKind, MaterialScope } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { Input, Select } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { ContentsCopy } from "./copy";

const KIND_OPTIONS = (c: ContentsCopy): { value: MaterialKind; label: string }[] => [
  { value: "COPY", label: c.kindCopy },
  { value: "IMAGE", label: c.kindImage },
  { value: "POSTER", label: c.kindPoster },
  { value: "VIDEO", label: c.kindVideo },
];

const SCOPE_OPTIONS = (c: ContentsCopy): { value: MaterialScope; label: string; hint: string }[] => [
  { value: "ALL", label: c.scopeAll, hint: c.scopeAllHint },
  { value: "COMMUNITY", label: c.scopeCommunity, hint: c.scopeCommunityHint },
  { value: "MERCHANT", label: c.scopeMerchant, hint: c.scopeMerchantHint },
];

/** `material` 为空 = 新增 */
export function MaterialDrawer({ c, material, onClose }: {
  c: ContentsCopy; material: Material | null; onClose: () => void;
}) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const kindOptions = KIND_OPTIONS(c);
  const scopeOptions = SCOPE_OPTIONS(c);
  const [form, setForm] = useState<{ title: string; kind: MaterialKind; content: string; scope: MaterialScope; scopeRefs: string }>(() => ({
    title: material?.title ?? "", kind: material?.kind ?? "COPY", content: material?.content ?? "",
    scope: material?.scope ?? "ALL", scopeRefs: material?.scopeRefs.join("、") ?? "",
  }));
  const save = useMutation({
    mutationFn: () =>
      api.saveMaterial({
        materialNo: material?.materialNo ?? "",
        title: form.title,
        kind: form.kind,
        content: form.content,
        scope: form.scope,
        // 逗号分隔 → 数组。范围选了社区/商家却不填对象，服务端会拒绝
        scopeRefs: form.scope === "ALL" ? [] : form.scopeRefs.split(/[,，\s]+/).filter(Boolean),
        langs: material?.langs ?? [],
      }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["materials"] }); notify.success(c.toastSaved); onClose(); },
  });

  return (
    <Drawer
      open
      onOpenChange={(o) => !o && onClose()}
      title={material ? c.drawerEdit : c.drawerNew}
      desc={material?.materialNo}
      footer={
        <>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button loading={save.isPending} onClick={() => save.mutate()}>{c.save}</Button>
        </>
      }
    >
      <div className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="ma-title" required>{c.fieldTitle}</Label>
          <Input id="ma-title" className="w-full" value={form.title}
            onChange={(e) => setForm((p) => ({ ...p, title: e.target.value }))} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="ma-kind">{c.fieldKind}</Label>
          <Select id="ma-kind" className="w-full" value={form.kind}
            onChange={(e) => setForm((p) => ({ ...p, kind: e.target.value as MaterialKind }))}>
            {kindOptions.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
          </Select>
        </div>
        <div className="space-y-1">
          <Label htmlFor="ma-content" required>{c.fieldContent}</Label>
          <Textarea id="ma-content" value={form.content} onChange={(v) => setForm((p) => ({ ...p, content: v }))}
            placeholder={form.kind === "COPY" ? c.contentPlaceholderCopy : c.contentPlaceholderFile} />
        </div>
        <div className="space-y-1">
          <Label htmlFor="ma-scope" required>{c.fieldScope}</Label>
          <Select id="ma-scope" className="w-full" value={form.scope}
            onChange={(e) => setForm((p) => ({ ...p, scope: e.target.value as MaterialScope }))}>
            {scopeOptions.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
          </Select>
          <p className="txt-caption text-muted-foreground">
            {scopeOptions.find((o) => o.value === form.scope)?.hint}
          </p>
        </div>
        {form.scope !== "ALL" && (
          <div className="space-y-1">
            <Label htmlFor="ma-refs" required>{form.scope === "COMMUNITY" ? c.fieldCommunityNo : c.fieldMerchantNo}</Label>
            <Input id="ma-refs" className="w-full" placeholder={form.scope === "COMMUNITY" ? c.refsPlaceholderCommunity : c.refsPlaceholderMerchant}
              value={form.scopeRefs} onChange={(e) => setForm((p) => ({ ...p, scopeRefs: e.target.value }))} />
            <p className="txt-caption text-muted-foreground">{c.refsHint}</p>
          </div>
        )}
      </div>
    </Drawer>
  );
}
