"use client";

// 订单凭证：平台凭证的上传与选用（各资金弹窗共用），买家凭证的查看。
import * as React from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import type { MallEvidencePurpose } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { Input, Select } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { showErr, type MallCopy } from "./shared";

/**
 * 运营凭证：预留键 → 上传字节（image/jpeg|png，≤10MB，每个键一次）→ 选中给核款/作废/出款用。
 *
 * ⚠️ 契约里没有「列出某单所有凭证」的接口。买家凭证随申报给出（见申报表的「买家凭证」列）；
 * 这里只列**本次打开弹窗期间上传的平台凭证键**，另给一个「按键查看」入口（键来自线下沟通或日志）。
 */
export function EvidenceBox({
  c, storeNo, orderNo, purposes, selected, onSelect,
}: { c: MallCopy; storeNo: string; orderNo: string; purposes: MallEvidencePurpose[]; selected: string; onSelect: (k: string) => void }) {
  const allow = useCan();
  const can = allow("commerce:mall:offline:evidence");
  const [purpose, setPurpose] = React.useState<MallEvidencePurpose>(purposes[0]!);
  const [keys, setKeys] = React.useState<{ key: string; purpose: string }[]>([]);
  const [lookup, setLookup] = React.useState("");
  const [preview, setPreview] = React.useState<string | null>(null);
  const fileRef = React.useRef<HTMLInputElement>(null);

  const upload = useMutation({
    mutationFn: async (file: File) => {
      if (!["image/jpeg", "image/png"].includes(file.type)) throw new Error(c.evidenceType);
      if (file.size > 10 * 1024 * 1024) throw new Error(c.evidenceSize);
      const t = await api.reserveOfflineEvidence(storeNo, orderNo, purpose);
      await api.uploadOfflineEvidence(storeNo, orderNo, t.assetKey, file);
      return t;
    },
    onSuccess: (t) => { setKeys((k) => [...k, { key: t.assetKey, purpose: t.purpose }]); onSelect(t.assetKey); notify.success(c.toastEvidence); },
  });
  const view = useMutation({
    mutationFn: (key: string) => api.offlineEvidenceUrl(storeNo, orderNo, key),
    onSuccess: (r) => setPreview(r.url),
  });

  if (!can) return <Notice tone="muted">{c.evidenceNoPerm}</Notice>;
  return (
    <div className="space-y-2 rounded-card border border-dashed border-border p-3">
      <div className="flex flex-wrap items-center gap-2">
        <span className="txt-label">{c.evidenceTitle}</span>
        <Select aria-label={c.evidencePurpose} value={purpose} onChange={(e) => setPurpose(e.target.value as MallEvidencePurpose)}>
          {purposes.map((p) => <option key={p} value={p}>{p}</option>)}
        </Select>
        <input ref={fileRef} type="file" accept="image/jpeg,image/png" className="sr-only focus-ring" aria-label={c.evidenceUpload}
          onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ""; }} />
        <Button size="sm" variant="outline" loading={upload.isPending} onClick={() => fileRef.current?.click()}>{c.evidenceUpload}</Button>
      </div>
      {keys.length > 0 && (
        <ul className="space-y-1">
          {keys.map((k) => (
            <li key={k.key} className="flex flex-wrap items-center gap-2">
              <CheckboxField label={`${k.key} · ${k.purpose}`} checked={selected === k.key} onChange={(v) => v === true && onSelect(k.key)} />
              <Button size="sm" variant="ghost" onClick={() => view.mutate(k.key)}>{c.btnView}</Button>
            </li>
          ))}
        </ul>
      )}
      <div className="flex flex-wrap items-center gap-2">
        <Input aria-label={c.evidenceLookup} className="w-56" placeholder={c.evidenceLookup} value={lookup} onChange={(e) => setLookup(e.target.value)} />
        <Button size="sm" variant="ghost" disabled={!lookup.trim()} onClick={() => view.mutate(lookup.trim())}>{c.btnView}</Button>
        <Button size="sm" variant="ghost" disabled={!lookup.trim()} onClick={() => onSelect(lookup.trim())}>{c.btnUseKey}</Button>
      </div>
      {selected && <p className="txt-caption text-muted-foreground">{fill(c.evidenceSelected, { k: selected })}</p>}
      {preview && (
        <div className="space-y-1">
          {/* 签名地址 5 分钟有效；预览只为核对，不缓存 */}
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src={preview} alt={c.evidenceTitle} className="max-h-64 rounded-card border border-border" />
          <Button size="sm" variant="ghost" onClick={() => setPreview(null)}>{c.btnClose}</Button>
        </div>
      )}
    </div>
  );
}

/**
 * 买家随申报上传的转账凭证：每张一个按钮，点开取 5 分钟签名地址预览。
 * 只为在银行流水里找到这笔钱 —— 核款仍以银行实际到账为准（申报 ≠ 到账）。
 */
export function ClaimReceipts({ c, storeNo, orderNo, keys }: { c: MallCopy; storeNo: string; orderNo: string; keys: string[] }) {
  const allow = useCan();
  const [preview, setPreview] = React.useState<string | null>(null);
  const view = useMutation({
    mutationFn: (key: string) => api.offlineEvidenceUrl(storeNo, orderNo, key),
    onSuccess: (r) => setPreview(r.url),
  });
  if (!keys.length) return <span className="txt-caption text-muted-foreground">—</span>;
  if (!allow("commerce:mall:offline:evidence")) return <span className="txt-caption text-muted-foreground">{fill(c.receiptN, { n: keys.length })}</span>;
  return (
    <div className="space-y-1">
      <span className="flex flex-wrap gap-1">
        {keys.map((k, i) => (
          <Button key={k} size="sm" variant="ghost" title={c.receiptsHelp} loading={view.isPending && view.variables === k}
            onClick={() => view.mutate(k)}>{fill(c.receiptN, { n: i + 1 })}</Button>
        ))}
      </span>
      {view.error && <span className="txt-caption text-destructive">{String((showErr(view.error) as Error)?.message ?? view.error)}</span>}
      {preview && (
        <div className="space-y-1">
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src={preview} alt={c.colReceipts} className="max-h-64 rounded-card border border-border" />
          <Button size="sm" variant="ghost" onClick={() => setPreview(null)}>{c.btnClose}</Button>
        </div>
      )}
    </div>
  );
}
