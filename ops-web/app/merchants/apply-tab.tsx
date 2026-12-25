"use client";

// 入驻审核（P-11.1.1）—— **已接真后端** `/ops/merchant/apply/**`。
//
// 与本页其余 tab 的关键差别：它操作的是**申请单**，不是商家。
// 通过之前商家还不存在，所以动作打在 applyNo 上。
// 曾经把审核建模成「商家的一个状态」，于是驳回的申请会在商家表里留下一行
// 从没开过张的僵尸商家，出现在每一处按主体聚合的地方（结算、积分、报表）。
//
// 这一页要解决的实际问题：**服务范围没人能填**。
// 商家申请时允许留空（ADR-009），本该由运营在通过时补 —— 而运营侧此前没有这个入口。
// 结果是商家通过审核、上完架，却对谁都不可见，且没有任何报错。
import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useCodeLabel } from "@/lib/api/master-data";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fmtMarketTime } from "@/lib/utils";
import type { AdmissionEntry, ApplyStatus, MerchantApply } from "@/lib/types";
import { SelfOperatedDetails } from "./self-operated-details";
import { usePaging } from "@/lib/use-paging";
import { DataTable, type Column } from "@/components/ui/data-table";
import { AdmissionDetailDrawer as Drawer, AdmissionDetailSection as DrawerSection, AdmissionDetailField as Field, AdmissionDetailGrid as FieldGrid } from "./admission-detail-layout";
import { FilterSelect } from "@/components/ui/filter-select";
import { Pagination } from "@/components/ui/misc";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { Notice } from "@/components/ui/notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ApplyApproveDialog, ApplyRejectDialog } from "./apply-decide-dialogs";
import type { MerchantsCopy } from "./copy";
import { useI18n } from "@/lib/i18n";

const STATUS_MAP: StatusMap<ApplyStatus> = {
  PENDING: { label: "待审核", tone: "warning" },
  REVIEWING: { label: "审核中", tone: "info" },
  APPROVED: { label: "已通过", tone: "success" },
  REJECTED: { label: "已驳回", tone: "danger" },
};

/** 服务范围的展示名。此前这一列直接显示 `COMMUNITY` —— 与行业/主体那两列同一个毛病 */
function scopeLabel(c: MerchantsCopy, scope?: string | null): string {
  if (scope === "CITY") return c.applyScopeCity;
  if (scope === "PLATFORM") return c.applyScopePlatform;
  return scope === "COMMUNITY" ? c.applyScopeCommunity : c.applyScopeEmpty;
}

/** 文案表是扁平的 Record<string,string>，枚举 → 文案的映射在组件里拼 */
const qualTypeLabel = (c: MerchantsCopy): Record<string, string> => ({
  BUSINESS_LICENSE: c.qualBUSINESS_LICENSE,
  FOOD_PERMIT: c.qualFOOD_PERMIT,
  FOOD_WORKSHOP: c.qualFOOD_WORKSHOP,
  OTHER: c.qualOTHER,
});

export function ApplyTab({ c, canAudit, canSelfOp=false, canViewApplications=true, unified=false, initialType="", canReadSubscription=false, onBehalfOnly=false, action }: { c: MerchantsCopy; canAudit: boolean; canSelfOp?:boolean; canViewApplications?:boolean; unified?:boolean; initialType?:""|"SELF_OPERATED"; canReadSubscription?:boolean; onBehalfOnly?:boolean; action?:React.ReactNode }) {
  const qc = useQueryClient();
  const i18n = useI18n();
  // 行业/主体的展示名来自后端主数据，不在这里再维护一份翻译
  const label = useCodeLabel();
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState(!unified && onBehalfOnly ? "PENDING,REVIEWING,APPROVED,REJECTED" : "");
  const [type,setType]=useState<""|"ON_BEHALF"|"SELF_OPERATED">(initialType);
  const [selfCurrent,setSelfCurrent]=useState<AdmissionEntry["selfOperated"]>(null);
  const { page, setPage, size, setSize } = usePaging();

  const [current, setCurrent] = useState<MerchantApply | null>(null);
  useEffect(()=>{setCurrent(null);setSelfCurrent(null);setDeciding(null);},[canAudit,canSelfOp,canViewApplications,onBehalfOnly]);
  /** 叠在详情上的决定弹窗：通过与驳回要填的东西完全不同，各一个 */
  const [deciding, setDeciding] = useState<"approve" | "reject" | null>(null);

  const subscription=useQuery({queryKey:["mall-subscription",current?.storeNo],queryFn:()=>api.mallSubscription(current!.storeNo!),enabled:!!current?.storeNo && canReadSubscription});
  const q = { keyword, status, page, size };
  const list = useQuery({ queryKey: ["applies", onBehalfOnly ? "on-behalf" : "review", q], queryFn: () => onBehalfOnly ? api.listOnBehalfApplies(q) : api.listApplies(q),enabled:!unified });
  const management = useQuery({queryKey:["applies","management",canAudit,canSelfOp,canViewApplications,onBehalfOnly,{...q,type}],queryFn:()=>api.listAdmissions({...q,type:type||undefined,status:status||undefined}),enabled:unified});

  const invalidate = () => qc.invalidateQueries({ queryKey: ["applies"] });

  const accept = useMutation({
    mutationFn: (applyNo: string) => api.acceptApply(applyNo),
    onSuccess: () => { invalidate(); notify.success(c.toastAccepted); },
  });

  function open(a: MerchantApply) {
    setDeciding(null);
    setCurrent(a);
  }

  const decided = current?.status === "APPROVED" || current?.status === "REJECTED";

  const columns: Column<MerchantApply>[] = [
    { header:c.applyColName,cell:(a)=><div className="space-y-1"><div className="max-w-56 truncate font-medium" title={a.name}>{a.name}</div><div className="max-w-56 truncate txt-caption text-muted-foreground" title={a.storeProfile?.name}>{a.storeProfile?.name || c.applyStoreUnprovided}</div></div> },
    { header:c.colContact,cell:(a)=><span>{a.contactName || "—"}</span> },
    { header: c.applyColStatus, cell: (a) => <StatusBadge value={a.status} map={STATUS_MAP} /> },
    { header: c.colCreatedAt, cell: (a) => <div className="max-w-24 whitespace-normal">{fmtMarketTime(a.createdAt, a.marketCode)}</div> },
    {
      header: c.colActions,
      // 窄屏钉在行尾：手机视口 375 —— 不钉的话
      // 要一路横滑到底才点得到「受理/查看」，而企微的入驻意向通知点进来就是这一页
      stickyEnd: true,
      cell: (a) => (
        <div className="flex gap-2">
          <Button size="sm" variant="ghost" onClick={() => open(a)}>
            {c.actionView}
          </Button>
          {canAudit && a.status === "PENDING" && (
            <Button size="sm" variant="ghost" disabled={accept.isPending} onClick={() => accept.mutate(a.applyNo)}>
              {c.applyActionAccept}
            </Button>
          )}
        </div>
      ),
    },
  ];
  const admissionStatuses: StatusMap<string> = {...STATUS_MAP,
    ACTIVE:{label:c.admissionActive,tone:"success"}, SUSPENDED:{label:c.admissionBanned,tone:"danger"}, FROZEN:{label:c.admissionFrozen,tone:"danger"},
    PENDING_LICENSE:{label:c.admissionPendingLicense,tone:"warning"}};
  const managementColumns: Column<AdmissionEntry>[] = [
    {header:c.admissionName,cell:r=><div className="max-w-56 truncate font-medium" title={r.name}>{r.name}</div>},
    {header:c.admissionType,cell:r=>r.type==="SELF_OPERATED"?c.admissionSelf:r.application?.onBehalf?c.admissionAssisted:c.admissionMerchant},
    {header:c.admissionOwner,cell:r=><span className="max-w-40 break-all">{r.ownerUserNo||"—"}</span>},
    {header:c.admissionStatus,cell:r=><StatusBadge value={r.status} map={admissionStatuses} />},
    {header:c.colCreatedAt,cell:r=>fmtMarketTime(r.createdAt, r.application?.marketCode)},
    {header:c.colActions,stickyEnd:true,cell:r=><div className="flex gap-2">
      {canAudit && r.application?.status==="PENDING" && <Button size="sm" variant="outline" onClick={()=>accept.mutate(r.application!.applyNo)}>{c.applyActionAccept}</Button>}
      <Button size="sm" variant="outline" onClick={()=>{if(r.application)open(r.application);else setSelfCurrent(r.selfOperated);}}>{c.actionView}</Button>
    </div>},
  ];

  return (
    <>
      <Toolbar
        search={keyword}
        onSearch={(v) => { setKeyword(v); setPage(1); }}
        searchPlaceholder={c.applySearchPh}
      >
        {unified&&<FilterSelect aria-label={c.admissionType} value={type} onChange={v=>{setType(v as typeof type);setPage(1);}} allLabel={c.admissionAll} options={[...(canViewApplications?[{value:"ON_BEHALF",label:c.admissionAssisted}]:[]),...(canSelfOp?[{value:"SELF_OPERATED",label:c.admissionSelf}]:[])]} />}
        <FilterSelect
          aria-label={unified?c.admissionStatus:c.applyColStatus}
          value={status}
          onChange={(v) => { setStatus(v); setPage(1); }}
          options={[
            ...(!unified && onBehalfOnly ? [{value:"PENDING,REVIEWING,APPROVED,REJECTED",label:c.obAllStatuses}] : []),
            { value: "", label: unified?c.obAllStatuses:c.applyFilterTodo },
            { value: "PENDING", label: STATUS_MAP.PENDING.label },
            { value: "REVIEWING", label: STATUS_MAP.REVIEWING.label },
            { value: "APPROVED", label: STATUS_MAP.APPROVED.label },
            { value: "REJECTED", label: STATUS_MAP.REJECTED.label },
            ...(unified&&canSelfOp?[{value:"ACTIVE",label:c.admissionActive}]:[]),
          ]}
        />
        {action && <div className="ms-auto">{action}</div>}
      </Toolbar>

      {unified?<DataTable columns={managementColumns} rows={management.data?.records??[]} loading={management.isPending} rowKey={r=>r.key} error={management.error} onRetry={()=>management.refetch()} empty={c.applyEmpty} />:<DataTable
        columns={columns}
        rows={list.data?.records ?? []}
        loading={list.isPending}
        rowKey={(a) => a.applyNo}
        empty={status || keyword.trim() ? c.applyEmpty : c.applyEmptyTodo}
        error={list.error}
        onRetry={() => list.refetch()}
      />}
      <Pagination
        page={page}
        size={size}
        total={(unified?management.data?.total:list.data?.total) ?? 0}
        onPage={setPage}
        onSize={(v) => { setSize(v); setPage(1); }}
      />
      <SelfOperatedDetails c={c} entry={selfCurrent} canAddStore={canSelfOp} onClose={()=>setSelfCurrent(null)} />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current?.name ?? ""}
        desc={current?.applyNo}
        width="w-[560px]"
        footer={canAudit && current && !decided ? (
          <>
            <Button variant="destructive" onClick={() => setDeciding("reject")}>{c.applyActionReject}</Button>
            <Button variant="outline" onClick={() => setCurrent(null)}>{i18n.t("common.cancel")}</Button>
            <Button onClick={() => setDeciding("approve")}>{c.applyActionApprove}</Button>
          </>
        ) : null}
      >
        {current && (
          <>
            <DrawerSection title={c.applySectionInfo} first>
              <FieldGrid>
                <Field label={c.applyColStatus}><StatusBadge value={current.status} map={STATUS_MAP} /></Field>
                <Field label={c.applyMarket}>{current.marketCode??"—"}</Field>
                <Field label={c.applyOwner} wide>{current.ownerUserNo??"—"}</Field>
                <Field label={c.colCreatedAt}>{fmtMarketTime(current.createdAt, current.marketCode)}</Field>
                <Field label={c.applyColScope}>{scopeLabel(c, current.serviceScope)}{current.communityNos?.length ? ` · ${current.communityNos.length}` : ""}</Field>
              </FieldGrid>
              {current.onBehalf && (
                <div className="mt-5 flex flex-wrap items-center gap-2">
                  <Badge tone="info">{c.applySourceOps}</Badge>
                  <Badge tone={current.agreedAt ? "success" : "warning"}>{current.agreedAt ? c.applyAgreed : c.applyNotAgreed}</Badge>
                </div>
              )}
              {current.rejectReason && <Notice tone="danger" className="mt-5 [overflow-wrap:anywhere]">{current.rejectReason}</Notice>}
            </DrawerSection>

            <DrawerSection title={c.applySectionBusiness}>
              <FieldGrid>
                <Field label={c.applyColSubject}>{label.subject(current.subject)}</Field>
                <Field label={c.applyColIndustry}>{label.industry(current.industry)}</Field>
                {/*
                  商家自述的行业：**只在有值时显示**（选了「其他」才有），
                  同「推荐人」那一栏的理由 —— 空着一栏比不显示更容易误读成「查不到」。
                  它是这张意向单里唯一说得出「平台还接不了的是哪一类」的地方。
                */}
                {current.industryNote ? (
                  <Field label={c.applyColIndustryNote} wide>{current.industryNote}</Field>
                ) : null}
                <Field label={c.colContact}>{current.contactName || "—"}</Field>
                <Field label={c.obContactPhone}>{current.contactPhone || "—"}</Field>
                {current.category && <Field label={c.applyColCategory} wide>{current.category}</Field>}
                {/* 推荐人：**只在有值时显示** —— 绝大多数申请没有，空着一栏比不显示更容易误读成「查不到」 */}
                {current.referrerPhone ? (
                  <Field label={c.applyColReferrer}>{current.referrerPhone}</Field>
                ) : null}
              </FieldGrid>
              {current.desc && <p className="mt-5 whitespace-pre-wrap txt-body text-muted-foreground [overflow-wrap:anywhere]">{current.desc}</p>}
              {current.asPickupPoint && <Badge className="mt-5">{c.applyAsPickup}</Badge>}
            </DrawerSection>

            {current.storeProfile && <DrawerSection title={c.applySectionStore}>
              <FieldGrid>
                <Field label={c.obStoreName} wide>{current.storeProfile.name}</Field>
                <Field label={c.obStoreAddress} wide>{current.storeProfile.address}</Field>
                <Field label={c.obStoreIndustry}>{label.industry(current.storeProfile.industryCode)} / {current.storeProfile.subIndustryCode}</Field>
                <Field label={c.obBusinessType}>{current.storeProfile.businessTypeCode}</Field>
              </FieldGrid>
            </DrawerSection>}

            {(current.merchantNo || current.storeNo) && <DrawerSection title={c.applySectionResult}>
              <FieldGrid>
                {current.merchantNo && <Field label={c.applyResultMerchant} wide>{current.merchantNo}</Field>}
                {current.storeNo && <Field label={c.applyResultStore} wide>{current.storeNo}</Field>}
                {current.storeNo && canReadSubscription && <Field label={c.applyViewSubscription} wide>
                  {subscription.error ? (subscription.error as Error).message : subscription.data
                    ? `${subscription.data.sources?.some(x=>x.permanent && x.planVersionNo===subscription.data!.currentPlanVersionNo) ? c.applyFreePlan : c.applyPaidPlan} · ${subscription.data.currency} · ${subscription.data.businessTypeCode}` : c.applySubscriptionMissing}
                </Field>}
              </FieldGrid>
            </DrawerSection>}

            {/*
              资质：需要执照的档位必传，免执照档位没有。缺它正是驳回的主因。

              **结构化的那份优先展示** —— 只列文件名的话，审核员看不出
              「这是执照还是食品证」「什么时候过期」，而通过之后转存进
              mch_qualification 的正是这一份，类型与有效期都来自它。
            */}
            {!!current.qualificationItems?.length && (
              <DrawerSection title={c.applySectionLicenses}>
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                  {current.qualificationItems.map((q, i) => (
                    <div key={i} className="min-w-0 rounded-card border p-4">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <Badge tone="info">{qualTypeLabel(c)[q.type] ?? q.type}</Badge>
                        <span className="txt-caption text-muted-foreground">
                          {q.expireAt ? fmtMarketTime(q.expireAt, current.marketCode) : c.applyQualForever}
                        </span>
                      </div>
                      <div className="mt-3 txt-caption tabular-nums [overflow-wrap:anywhere]">{q.code || "—"}</div>
                      {q.imageUrl && (
                        <a className="focus-ring" href={q.imageUrl} target="_blank" rel="noreferrer">
                          {/* eslint-disable-next-line @next/next/no-img-element */}
                          <img src={q.imageUrl} alt={qualTypeLabel(c)[q.type] ?? q.type} className="mt-3 h-36 w-full rounded-card bg-muted/30 object-contain" />
                        </a>
                      )}
                    </div>
                  ))}
                </div>
              </DrawerSection>
            )}

            {/*
              旧字段：只有图片 URL。**单独一块并标注「非结构化」** ——
              与上面那份混在一起，审核员会以为这些也带类型与有效期。
            */}
            {!!current.licenses?.length && (
              <DrawerSection title={c.applySectionRawFiles}>
                <div className="mt-1 flex flex-wrap gap-2">
                  {current.licenses.map((url) => (
                    <a key={url} href={url} target="_blank" rel="noreferrer" className="focus-ring txt-body underline [overflow-wrap:anywhere]">
                      {url.split("/").pop()}
                    </a>
                  ))}
                </div>
              </DrawerSection>
            )}

          </>
        )}
      </Drawer>

      {current && deciding === "approve" && (
        // 通过后留在详情里：商家号与门店号是服务端刚生成的，运营要当场抄走
        <ApplyApproveDialog c={c} apply={current} onClose={() => setDeciding(null)} onDone={(r) => { setDeciding(null); setCurrent(r); }} />
      )}
      {current && deciding === "reject" && (
        <ApplyRejectDialog c={c} apply={current} onClose={() => setDeciding(null)} onDone={() => { setDeciding(null); setCurrent(null); }} />
      )}
    </>
  );
}
