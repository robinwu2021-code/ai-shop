"use client";

// 餐饮点餐能力：平台逐店打开先付堂食、设用餐时长。收款方案归商家，这里只读。
// 接口在餐饮插件（/ops/x/food/store-capability/*），保存带读到的 version。
import { useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { isApiError } from "@/lib/api/error";
import { notify } from "@/lib/notify";
import type { FoodStoreCapability, StoreGovern } from "@/lib/types";
import { useCan } from "@/lib/use-can";
import { fill, useCopy } from "@/lib/use-copy";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { CheckboxField } from "@/components/ui/checkbox";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer, DrawerFooter, Field } from "@/components/ui/drawer";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ErrorState, Skeleton } from "@/components/ui/misc";
import { Notice } from "@/components/ui/notice";
import { FOOD_CAPABILITY_COPY } from "./food-capability-copy";

const NOT_FOUND = 10404;
const CONFLICT = 10409;
const hasCode = (e: unknown, code: number) => isApiError(e) && e.code === code;

export function FoodCapabilityDrawer({ store, onClose }: { store: StoreGovern; onClose: () => void }) {
  const c = useCopy(FOOD_CAPABILITY_COPY);
  const query = useQuery({
    queryKey: ["food-store-capability", store.merchantNo, store.storeNo],
    queryFn: () => api.getFoodStoreCapability(store.merchantNo, store.storeNo),
    retry: (count, e) => !hasCode(e, NOT_FOUND) && count < 1,
    // 不留缓存：每次打开都按最新的 version 改
    gcTime: 0,
    // 改到一半断网恢复时不自动重取，免得把正在改的冲掉
    refetchOnReconnect: false,
  });
  return (
    <Drawer open onOpenChange={(o) => !o && onClose()} title={c.title} desc={`${store.name} · ${store.storeNo} · ${store.merchantName}`}>
      {query.isFetching ? <Skeleton className="h-40 w-full" />
        : hasCode(query.error, NOT_FOUND) ? (
          <Notice tone="warning">
            <p className="font-medium">{c.missingTitle}</p>
            <p className="mt-1">{c.missingHint}</p>
            <Button size="sm" variant="outline" className="mt-2" onClick={() => void query.refetch()}>{c.recheck}</Button>
          </Notice>
        )
          : query.error ? <ErrorState error={query.error} onRetry={() => void query.refetch()} />
            : query.data && (
              <CapabilityForm key={query.dataUpdatedAt} name={store.name} data={query.data} onRefresh={() => void query.refetch()} />
            )}
    </Drawer>
  );
}

/** 每次取到或存好新值都重新挂载，表单总是从最新的值开始 */
function CapabilityForm({ name, data, onRefresh }: { name: string; data: FoodStoreCapability; onRefresh: () => void }) {
  const c = useCopy(FOOD_CAPABILITY_COPY);
  const canEdit = useCan()("system:industry:update");
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const [prepay, setPrepay] = useState(data.prepayDineIn);
  const [minutes, setMinutes] = useState(String(data.prepayDiningMinutes));
  const [conflict, setConflict] = useState(false);
  // 内容没变的重试沿用同一个键，断网重点不会写两次
  const attempt = useRef<{ body: string; key: string } | null>(null);

  const save = useMutation({
    mutationFn: () => {
      const { entityNo, storeNo, postpayDeferRetailOrder, version } = data;
      const body = { entityNo, storeNo, prepayDineIn: prepay, prepayDiningMinutes: Number(minutes), postpayDeferRetailOrder, version };
      const text = JSON.stringify(body);
      if (attempt.current?.body !== text) attempt.current = { body: text, key: crypto.randomUUID() };
      return api.saveFoodStoreCapability(body, attempt.current.key);
    },
    onSuccess: (next) => {
      qc.setQueryData(["food-store-capability", data.entityNo, data.storeNo], next);
      notify.success(c.saved);
    },
    onError: (e) => setConflict(hasCode(e, CONFLICT)),
  });

  const valid = /^\d+$/.test(minutes) && Number(minutes) >= 1 && Number(minutes) <= 1440;
  const changed = prepay !== data.prepayDineIn || Number(minutes) !== data.prepayDiningMinutes;
  const locked = !canEdit || conflict || save.isPending;

  const submit = () => {
    if (!prepay || data.prepayDineIn) { save.mutate(); return; }
    void confirm({
      title: fill(c.confirmTitle, { name }),
      desc: data.payPolicy === "PREPAY" ? c.confirmDesc : c.confirmDescPostpay,
      confirmText: c.confirmOk,
      // 版本冲突再点也不会成功：收起确认框，让人看到抽屉里的刷新提示；其余失败留在框里可再试
      action: () => save.mutateAsync().catch((e: unknown) => { if (!hasCode(e, CONFLICT)) throw e; }),
    });
  };

  return (
    <>
      {!canEdit && <ReadOnlyNotice what={c.readOnlyWhat} perm="system:industry:update" />}
      {conflict && (
        <Notice tone="danger">
          <p role="alert">{c.conflict}</p>
          <Button size="sm" variant="outline" className="mt-2" onClick={onRefresh}>{c.refresh}</Button>
        </Notice>
      )}
      <Field label={c.payPolicy}>{data.payPolicy === "PREPAY" ? c.prepay : c.postpay}</Field>
      {data.payPolicy !== "PREPAY" && <Notice tone="warning">{c.postpayNote}</Notice>}
      <div className="mb-4">
        <CheckboxField label={c.prepayDineIn} checked={prepay} disabled={locked} onChange={(v) => setPrepay(v === true)} />
        <p className="mt-1 txt-caption text-muted-foreground">{c.prepayDineInHint}</p>
      </div>
      <div className="mb-4">
        <Label htmlFor="food-dining-minutes">{c.minutes}</Label>
        <Input
          id="food-dining-minutes" type="number" min={1} max={1440} step={1} className="mt-1 w-full" value={minutes} disabled={locked}
          aria-invalid={!valid || undefined} aria-describedby="food-dining-minutes-hint" onChange={(e) => setMinutes(e.target.value)}
        />
        <p id="food-dining-minutes-hint" className={valid ? "mt-1 txt-caption text-muted-foreground" : "mt-1 txt-caption text-destructive"}>
          {valid ? c.minutesHint : c.minutesInvalid}
        </p>
      </div>
      <Field label={c.defer}>
        <Badge tone={data.postpayDeferRetailOrder ? "warning" : "muted"}>{data.postpayDeferRetailOrder ? c.deferOn : c.deferOff}</Badge>
        <p className="mt-1 txt-caption text-muted-foreground">{c.deferHint}</p>
      </Field>
      {canEdit && (
        <DrawerFooter>
          <Button disabled={!valid || !changed || conflict} loading={save.isPending} onClick={submit}>{c.save}</Button>
        </DrawerFooter>
      )}
      {dialog}
    </>
  );
}
