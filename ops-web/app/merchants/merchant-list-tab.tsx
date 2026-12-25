"use client";

// 商家档案：主体列表 + 只读详情。核心表 mch_entity。
//
// 详情、履约、人员、支付各是一个抽屉，从操作列「更多」进 —— 它们回答的是四个不同的问题，
// 此前挤在同一个抽屉的四个页签里，想看人员得先开详情再切过去。
import { useState } from "react";
import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { useI18n } from "@/lib/i18n";
import { useCan } from "@/lib/use-can";
import { MAX_MERCHANT_BREACH } from "@/lib/constants";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import type { Merchant } from "@/lib/types";
import { ARCHIVE_LABEL_KEY, ShowArchivedToggle, UNARCHIVE_LABEL_KEY, archiveConfirm, archivedRowClass, unarchiveConfirm } from "@/components/archive";
import { MerchantStatusBadge, VerifiedBadge, useMerchantStatusMap, useMerchantTierLabel } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import type { Column } from "@/components/ui/data-table";
import { Drawer, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { MerchantsCopy as Copy } from "./copy";
import { FulfillmentBlock } from "./fulfillment-block";
import { PayServiceBlock, PAY_APPLY_PERM } from "./pay-service-block";
import { StaffBlock } from "./staff-block";

const TIER_OPTIONS = (c: Copy) => [
  { value: "PERSONAL", label: c.tierPersonal },
  { value: "INDIVIDUAL", label: c.tierIndividual },
  { value: "COMPANY", label: c.tierCompany },
];

/** 同一时刻只开一个抽屉 */
type DrawerState = { mode: "view" | "fulfillment" | "staff" | "payment"; merchant: Merchant };

export function MerchantListTab({ c }: { c: Copy }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const allow = useCan();
  const statusMap = useMerchantStatusMap();
  const tierLabel = useMerchantTierLabel();
  const { confirm, dialog } = useConfirm();

  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const [tier, setTier] = useState("");
  const [showArchived, setShowArchived] = useState(false);
  const { page, setPage, size, setSize } = usePaging();
  const [drawer, setDrawer] = useState<DrawerState | null>(null);
  const close = () => setDrawer(null);

  const canArchive = allow("merchant:apply:audit");
  const canVerify = canArchive && allow("merchant:verify:grant");
  const canPay = allow(PAY_APPLY_PERM);

  const q = { keyword, tier, showArchived, page, size, status };
  const list = useQuery({ queryKey: ["merchants", q], queryFn: () => api.listMerchants(q) });

  // 写操作统一走这里：失败的 toast 由 Providers 的 mutationCache 兜住，不用逐处 catch。
  const invalidate = () => qc.invalidateQueries({ queryKey: ["merchants"] });

  const verifyMut = useMutation({
    mutationFn: (v: { merchantNo: string; verified: boolean }) => api.setMerchantVerified(v.merchantNo, v.verified),
    onSuccess: (m) => {
      invalidate();
      // 从详情里点的：详情跟着换成服务端回的最新一份
      setDrawer((d) => (d && d.merchant.merchantNo === m.merchantNo ? { ...d, merchant: m } : d));
      notify.success(m.verified ? c.toastVerifyGranted : c.toastVerifyRevoked);
    },
  });

  const archiveMut = useMutation({
    mutationFn: (v: { merchantNo: string; restore: boolean }) =>
      v.restore ? api.unarchiveMerchant(v.merchantNo) : api.archiveMerchant(v.merchantNo),
    onSuccess: invalidate,
  });

  const canToggleVerify = (m: Merchant) => canVerify && m.status === "ACTIVE";
  /** 毁约达上限的不能授予（与「认证标」页同一口径）；已有标的仍可撤销 */
  const grantBlocked = (m: Merchant) => !m.verified && m.breachCount >= MAX_MERCHANT_BREACH;
  const askVerify = (m: Merchant) => void confirm({
    title: m.verified ? c.confirmRevokeTitle : c.confirmGrantTitle,
    desc: fill(m.verified ? c.confirmRevokeDesc : c.confirmGrantDesc, { name: m.name }),
    danger: m.verified,
    action: () => verifyMut.mutateAsync({ merchantNo: m.merchantNo, verified: !m.verified }),
  });
  const askArchive = (m: Merchant) => void confirm(m.archivedAt
    ? unarchiveConfirm(c.entity, m.name, () => archiveMut.mutateAsync({ merchantNo: m.merchantNo, restore: true }))
    : archiveConfirm(c.entity, m.name, m.merchantNo, () => archiveMut.mutateAsync({ merchantNo: m.merchantNo, restore: false })));

  const columns: Column<Merchant>[] = [
    { header: c.colNo, cell: (m) => m.merchantNo, numeric: true, align: "start" },
    {
      header: c.colName,
      cell: (m) => (
        <div className="flex items-center gap-2">
          <span className="truncate">{m.name}</span>
          <VerifiedBadge verified={m.verified} />
        </div>
      ),
    },
    {
      header: c.colLegalForm,
      /*
       * 准入档位完全由它决定：保证金、限额、禁售品类都按它取策略。
       * 不显示的话，运营看得到「这家被限额 500」却看不到「因为它是小微」——
       * 看得到结果看不到原因，只会引出一通电话。
       *
       * 自然人标 warning：它是唯一一档带硬限制的（无照 → 禁归集、限行业），一眼要能挑出来。
       */
      cell: (m) => (m.legalForm === "NATURAL_PERSON"
        ? <Badge tone="warning">{c.formMicro}</Badge>
        : m.legalForm === "INDIVIDUAL"
          ? <Badge tone="muted">{c.formIndividual}</Badge>
          : m.legalForm === "ENTERPRISE"
            ? <Badge tone="muted">{c.formEnterprise}</Badge>
            // 存量商家可能没有这个字段 —— 显示「未知」而不是空白，
            // 空白会被读成「企业」（最常见的那一档）
            : <span className="text-muted-foreground">{c.formUnknown}</span>),
    },
    {
      header: c.colFundsMode,
      /*
       * 资金路径（轴②）：钱先进谁的账户。
       *
       * 与上一列的「主体档位」放在一起是刻意的 —— **能走哪条由档位决定**，
       * 而不是平台自选。运营看不到它，就理解不了「为什么这家店改不了归集」。
       *
       * 直连标 info：它是尚未落地的那条（要 EDI + 收付通），一眼要能挑出来。
       */
      cell: (m) => (m.fundsMode === "DIRECT"
        ? <Badge tone="info">{c.fundsDirect}</Badge>
        : <Badge tone="muted">{c.fundsAggregated}</Badge>),
    },
    { header: c.colTier, cell: (m) => tierLabel(m.tier) },
    { header: c.colCommunity, cell: (m) => m.communityNos.join("、") },
    {
      header: c.colContact,
      // 两个字段都可能为空（老数据、或入驻时没填）——
      // 模板字符串会把 null 原样拼进去，列表里就出现一行「null null」
      cell: (m) => [m.contactName, m.contactPhone].filter(Boolean).join(" ") || "-",
    },
    { header: c.colStatus, cell: (m) => <MerchantStatusBadge value={m.status} /> },
    // 分账接收方未报备 = 结算走不通（ADR-002），列表就要能看出来，别等到打款那天
    { header: c.colSettleAccount, cell: (m) => (m.settleAccountReady == null ? c.settleUnknown : m.settleAccountReady ? c.settleReady : <span className="text-[var(--warning)]">{c.settleNotReady}</span>) },
    { header: c.colCreatedAt, cell: (m) => fmtTime(m.createdAt) },
    {
      header: c.colActions,
      cell: (m) => (
        <div className="flex flex-nowrap items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setDrawer({ mode: "view", merchant: m })}>{c.actionView}</Button>
          <RowActions actions={[
            { label: c.fieldFulfillment, onSelect: () => setDrawer({ mode: "fulfillment", merchant: m }) },
            { label: c.fieldStaff, onSelect: () => setDrawer({ mode: "staff", merchant: m }) },
            canPay && { label: c.payServiceField, onSelect: () => setDrawer({ mode: "payment", merchant: m }) },
            canToggleVerify(m) && {
              label: m.verified ? c.actionRevokeVerify : grantBlocked(m) ? fill(c.grantBlocked, { n: m.breachCount }) : c.actionGrantVerify,
              danger: m.verified, disabled: grantBlocked(m), onSelect: () => askVerify(m),
            },
            canArchive && {
              label: t(m.archivedAt ? UNARCHIVE_LABEL_KEY : ARCHIVE_LABEL_KEY), danger: !m.archivedAt, onSelect: () => askArchive(m),
            },
          ]} />
        </div>
      ),
    },
  ];

  const current = drawer?.merchant;
  const onOpenChange = (o: boolean) => { if (!o) close(); };

  return (
    <>
      <Toolbar
        search={keyword}
        onSearch={(v) => { setKeyword(v); setPage(1); }}
        searchPlaceholder={c.searchPlaceholder}
      >
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
        <FilterSelect aria-label={c.filterTier} value={tier} onChange={(v) => { setTier(v); setPage(1); }} options={TIER_OPTIONS(c)} allLabel={c.filterTierAll} />
        <ShowArchivedToggle checked={showArchived} onChange={(v) => { setShowArchived(v); setPage(1); }} />
      </Toolbar>

      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(m) => m.merchantNo}
        rowClassName={archivedRowClass}
        empty={c.empty}
      />

      <Drawer
        open={drawer?.mode === "view"}
        onOpenChange={onOpenChange}
        title={current?.name ?? ""}
        desc={current?.merchantNo}
        width="w-[560px]"
        /*
          受理 / 通过 / 驳回这三个动作属于申请单，不属于商家档案。
          它们曾经建在 `merchant.status` 上 —— 而那个字段是经营状态
          （能不能做生意），不是审核状态（这次申请审到哪了）。
          后端刻意分成两张表：一家已在正常经营、又提交了第二张执照的商家，
          在合成一个字段的模型里 status 该填什么无解，而「一人多主体」是常见情形。
          审核动作请到「入驻申请」页操作（/ops/merchant/apply/audit）。
        */
        footer={
          // 只在真有动作时出底栏：空底栏是一条什么都点不了的灰带
          current && canToggleVerify(current) ? (
            <Button variant="outline" disabled={grantBlocked(current)} onClick={() => askVerify(current)}>
              {current.verified ? c.actionRevokeVerify : grantBlocked(current) ? fill(c.grantBlocked, { n: current.breachCount }) : c.actionGrantVerify}
            </Button>
          ) : null
        }
      >
        {current && (
          <div className="space-y-4">
            <FieldGrid>
              <Field className="mb-3" label={c.colStatus}><MerchantStatusBadge value={current.status} /></Field>
              <Field className="mb-3" label={c.fieldTier}>{tierLabel(current.tier)}</Field>
              <Field className="mb-3" label={c.colCommunity}>
                {/*
                  只读：选社区是审核动作的一部分（通过审核必须先选社区，ADR-009），
                  而审核已经归到申请单那边。在商家档案上再放一个可编辑的社区选择器，
                  等于给同一件事开两个入口，两边写的还不一定一致。
                */}
                {current.communityNos.join("、") || "-"}
              </Field>
              <Field className="mb-3" label={c.colContact}>{current.contactName}</Field>
              {/* 手机号在平台端也只展示掩码：完整号码属于越权边界（矩阵 §2.3 / M11） */}
              <Field className="mb-3" label={c.fieldPhone}>{current.contactPhone}</Field>
              <Field className="mb-3" label={c.fieldBreach}>{current.breachCount}</Field>
              <Field className="mb-3" label={c.colSettleAccount}>{current.settleAccountReady == null ? c.settleUnknown : current.settleAccountReady ? c.settleReady : c.settleNotReady}</Field>
              <Field className="mb-3" label={c.fieldPickupIntent}>
                {current.asPickupPoint ? c.pickupWanted : c.pickupNo}
              </Field>
              <Field className="mb-3" label={c.colCreatedAt}>{fmtTime(current.createdAt)}</Field>
            </FieldGrid>
            <Field label={c.fieldCategories}>{current.categoryCodes.join("、") || "-"}</Field>
            <Field label={c.fieldRemark}>
              {current.auditRemark || "-"}
            </Field>

            {/*
              门店入口（P-11.2.1a）。需求要两个入口：这里 + 独立检索页，
              **此前只有后者** —— 运营在商家详情里看不到这家有几个店，
              得另开一页再手输主体号筛。门店列表本身在那一页，这里只给一条路径过去，
              不在抽屉里再画一遍表。
            */}
            <Field label={c.fieldStores}>
              {/*
                asChild：一个可聚焦元素，焦点环跟着按钮走（见 stores-tab 里那段说明）。
                data-audit-skip 的理由同样写在那儿 —— 静态扫看不到运行时合成的类名，
                而浏览器实测这个 <a> 确实带 focus-ring。
              */}
              <Button size="sm" variant="outline" asChild>
                <Link href={`/merchants?tab=stores&merchantNo=${encodeURIComponent(current.merchantNo)}`} data-audit-skip="button-aschild" onClick={() => close()}>
                  {c.viewStores}
                </Link>
              </Button>
            </Field>
          </div>
        )}
      </Drawer>

      {/* 履约矩阵、人员名单、支付状态各自成抽屉：打开哪个才取哪个的数 */}
      <Drawer open={drawer?.mode === "fulfillment"} onOpenChange={onOpenChange} width="w-[720px]"
        title={c.fieldFulfillment} desc={current && `${current.name} · ${current.merchantNo}`}>
        {current && <FulfillmentBlock merchantNo={current.merchantNo} />}
      </Drawer>
      <Drawer open={drawer?.mode === "staff"} onOpenChange={onOpenChange} width="w-[560px]"
        title={c.fieldStaff} desc={current && `${current.name} · ${current.merchantNo}`}>
        {current && <StaffBlock merchantNo={current.merchantNo} />}
      </Drawer>
      <Drawer open={canPay && drawer?.mode === "payment"} onOpenChange={onOpenChange} width="w-[560px]"
        title={c.payServiceField} desc={current && `${current.name} · ${current.merchantNo}`}>
        {current && <PayServiceBlock merchantNo={current.merchantNo} c={c} />}
      </Drawer>

      {dialog}
    </>
  );
}
