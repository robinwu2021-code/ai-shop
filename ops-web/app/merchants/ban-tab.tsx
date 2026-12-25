"use client";

// 违规处置与封禁（P-11.1.4）。核心表 mch_violation；判断依据在信用档案（credit-tab）。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import { MERCHANT_TRANSITIONS } from "@/lib/types";
import type { Merchant, Violation, ViolationAction, ViolationType } from "@/lib/types";
import type { Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { StatusBadge } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import type { MerchantsCopy } from "./copy";
import { MerchantBrief } from "./merchant-brief";
import { violationActionMap, violationTypeMap } from "./violation-maps";
import { useI18n } from "@/lib/i18n";
import { storeStateOf } from "@ai-shop/core/store-state";

/** 快捷按钮只铺前几家：再多就把表格挤出视野了，其余靠搜索缩小 */
const QUICK_PICKS = 8;

/** 违规处置与封禁：动作在这里，依据在信用档案那一页。 */
export function BanTab({ c, canBan }: { c: MerchantsCopy; canBan: boolean }) {
  const qc = useQueryClient();
  const i18n = useI18n();
  const { confirm, dialog } = useConfirm();
  const typeMap = violationTypeMap(c);
  const actionMap = violationActionMap(c);
  const [keyword, setKeyword] = useState("");
  const [type, setType] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [target, setTarget] = useState<Merchant | null>(null);
  const [form, setForm] = useState<{ type: ViolationType; action: ViolationAction; detail: string; storeNo: string }>({
    type: "BREACH", action: "WARN", detail: "", storeNo: "",
  });

  const q = { keyword, type, page, size };
  const violations = useQuery({ queryKey: ["violations", q], queryFn: () => api.listViolations(q) });
  const merchants = useQuery({
    queryKey: ["merchants", "ban", keyword],
    queryFn: () => api.listMerchants({ keyword, size: QUICK_PICKS }),
  });
  // 被封禁的单独查：从上面那几家里挑，排在后面的封禁商家就没有解封入口了
  const suspended = useQuery({
    queryKey: ["merchants", "banned", keyword],
    queryFn: () => api.listMerchants({ keyword, status: "SUSPENDED", size: 100 }),
  });

  /*
   * 该商家的门店，只在选中商家后拉：门店级处置要选**具体哪一家**，
   * 让人手敲门店号等于把一次选择变成一次记忆测验，敲错了压的是别人家的店。
   */
  const stores = useQuery({
    queryKey: ["stores-govern", "ban", target?.merchantNo],
    queryFn: () => api.listStores({ merchantNo: target!.merchantNo, size: 100 }),
    enabled: !!target,
  });

  const record = useMutation({
    mutationFn: () => api.recordViolation({
      merchantNo: target!.merchantNo,
      type: form.type,
      action: form.action,
      detail: form.detail,
      // storeNo 只跟着门店级动作走：主体级处置带上它，读记录的人会以为只压了那一家
      storeNo: form.action === "STORE_OFFLINE" ? form.storeNo : undefined,
    }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["violations"] });
      qc.invalidateQueries({ queryKey: ["merchants"] });
      qc.invalidateQueries({ queryKey: ["stores-govern"] });
      setTarget(null);
      notify.success(c.toastViolationRecorded);
    },
  });

  const unban = useMutation({
    mutationFn: (m: Merchant) => // 解封 = 回到可经营（ACTIVE），不是「审核通过」
      api.setMerchantStatus(m.merchantNo, "ACTIVE", c.unbanRemark),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["merchants"] });
      notify.success(c.toastUnbanned);
    },
  });

  const columns: Column<Violation>[] = [
    { header: c.colViolationNo, cell: (v) => v.violationNo, numeric: true, align: "start" },
    { header: c.colName, cell: (v) => v.merchantName },
    { header: c.colViolationType, cell: (v) => <StatusBadge map={typeMap} value={v.type} /> },
    { header: c.colViolationAction, cell: (v) => <StatusBadge map={actionMap} value={v.action} /> },
    // 空 = 主体级处置（作用于全部门店），不是「漏填了门店」
    { header: c.vlStoreLabel, cell: (v) => v.storeNo ?? <span className="text-muted-foreground">—</span> },
    { header: c.colDetail, cell: (v) => v.detail },
    { header: c.colAt, cell: (v) => fmtTime(v.at) },
    { header: c.colOperator, cell: (v) => v.operator },
  ];

  const banned = suspended.data?.records ?? [];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchViolations}>
        <FilterSelect aria-label={c.filterViolationType} value={type} onChange={(v) => { setType(v); setPage(1); }}
          options={typeMap} allLabel={c.filterViolationTypeAll} />
      </Toolbar>

      {/* 先选商家再记违规：从「商家」出发而不是从「新建一条记录」出发，
          是因为处置的第一步永远是确认对象，而不是填表 */}
      {canBan && (
        <div className="mb-4 flex flex-wrap items-center gap-2">
          {(merchants.data?.records ?? []).map((m) => (
            <Button key={m.merchantNo} size="sm" variant="outline"
              onClick={() => { setTarget(m); setForm({ type: "BREACH", action: "WARN", detail: "", storeNo: "" }); }}>
              {fill(c.btnRecordFor, { name: m.name })}
            </Button>
          ))}
          {(merchants.data?.total ?? 0) > QUICK_PICKS && (
            <span className="txt-caption text-muted-foreground">
              {fill(c.quickPickMore, { n: merchants.data!.total, shown: QUICK_PICKS })}
            </span>
          )}
        </div>
      )}

      {banned.length > 0 && (
        <div className="mb-4 space-y-2">
          <p className="txt-label text-muted-foreground">{c.secBanned}</p>
          <div className="flex flex-wrap gap-2">
            {banned.map((m) => (
              <div key={m.merchantNo} className="flex items-center gap-2 rounded-[var(--r-chip)] bg-muted px-3 py-1">
                <span className="txt-body">{m.name}</span>
                <Button size="sm" variant="ghost" disabled={!canBan} onClick={() => void confirm({
                  title: fill(c.unbanTitle, { name: m.name }), desc: c.unbanDesc,
                  action: () => unban.mutateAsync(m),
                })}>{c.actionUnban}</Button>
              </div>
            ))}
          </div>
        </div>
      )}

      <PagedTable
        query={violations} page={page} size={size} onPage={setPage} onSize={setSize}
        columns={columns} loading={violations.isLoading}
        rowKey={(v) => v.violationNo}
        empty={c.emptyViolation}
      />

      <Drawer
        open={!!target}
        onOpenChange={(o) => !o && setTarget(null)}
        title={target ? fill(c.recordTitle, { name: target.name }) : ""}
        width="w-[560px]"
        footer={
          <>
          <Button variant="outline" onClick={() => setTarget(null)}>{i18n.t("common.cancel")}</Button>
          <Button
            loading={record.isPending}
            // 门店级处置没选门店就发出去，后端会拒 —— 前端先拦一道，
            // 不然人填完一整份表单才被退回来
            disabled={form.action === "STORE_OFFLINE" && !form.storeNo}
            onClick={() => record.mutate()}
          >
            {c.btnRecordViolation}
          </Button>
          </>
        }
      >
        {target && (
          <div>
            <DrawerSection first title={c.secBrief}>
              <MerchantBrief c={c} m={target} />
            </DrawerSection>
            <DrawerSection title={c.secViolationForm}>
              <div className="mb-3 space-y-1">
                <Label htmlFor="vl-type" required>{c.colViolationType}</Label>
                <Select id="vl-type" className="w-full" value={form.type}
                  onChange={(e) => setForm((p) => ({ ...p, type: e.target.value as ViolationType }))}>
                  {Object.entries(typeMap).map(([k, v]) => <option key={k} value={k}>{v.label}</option>)}
                </Select>
              </div>
              <div className="mb-3 space-y-1">
                <Label htmlFor="vl-action" required>{c.colViolationAction}</Label>
                <Select id="vl-action" className="w-full" value={form.action}
                  onChange={(e) => setForm((p) => ({ ...p, action: e.target.value as ViolationAction }))}>
                  {Object.entries(actionMap).map(([k, v]) => (
                    // 封禁只在状态机允许时可选：已封禁的再封会抛错，选项摆出来是在骗人点一次
                    <option key={k} value={k}
                      disabled={k === "SUSPEND" && !MERCHANT_TRANSITIONS[target.status].includes("SUSPENDED")}>
                      {v.label}
                    </option>
                  ))}
                </Select>
              </div>
              {/* 门店级处置才出这一格：其余动作作用于该商家的全部门店，
                  摆一个用不上的门店选择器会让人以为「不选就是全选」 */}
              {form.action === "STORE_OFFLINE" && (
                <div className="mb-3 space-y-1">
                  <Label htmlFor="vl-store" required>{c.vlStoreLabel}</Label>
                  <Select id="vl-store" className="w-full" value={form.storeNo}
                    onChange={(e) => setForm((p) => ({ ...p, storeNo: e.target.value }))}>
                    <option value="">{c.vlStorePick}</option>
                    {(stores.data?.records ?? []).map((s) => (
                      // 已被压下 / 已关店的店不可选：重复压一次会抛错，摆出来是在骗人点
                      <option key={s.storeNo} value={s.storeNo}
                        disabled={storeStateOf(s).offline || storeStateOf(s).lifecycle === "CLOSED"}>
                        {s.name} · {s.storeNo}
                      </option>
                    ))}
                  </Select>
                  {stores.data && stores.data.records.length === 0 && (
                    <p className="txt-caption text-muted-foreground">{c.vlStoreEmpty}</p>
                  )}
                </div>
              )}
              <Field className="mb-0" label={c.colDetail}>
                <Textarea value={form.detail} onChange={(v) => setForm((p) => ({ ...p, detail: v }))}
                  placeholder={c.detailPlaceholder} rows={3} />
              </Field>
            </DrawerSection>
          </div>
        )}
      </Drawer>
      {dialog}
    </>
  );
}
