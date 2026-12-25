"use client";

// 会员卡与权益（矩阵 P-7.4）。
//
// 这一域只有一句话：**卖出去的是承诺，不是配置**。
// 界面因此把「有人持卡」做成了显性的锁：有持卡人的卡，权益与月费的输入框直接禁用，
// 旁边写清"要调整请新建一张卡并把这张停售"——而不是让人改到一半才被服务端拒。
import { bpToPercent } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { fmtTime, money } from "@/lib/utils";
import { MIN_MEMBER_DISCOUNT } from "@/lib/constants";
import { MEMBER_CARD_TRANSITIONS } from "@/lib/types";
import type { Benefit, MemberCard, MemberCardStatus } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { FilterSelect } from "@/components/ui/filter-select";
import { StatusBadge, type StatusMap } from "@/components/ui/status-badge";
import { Toolbar } from "@/components/ui/toolbar";
import { HelpNote } from "@/components/ui/help-note";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { RowActions } from "@/components/ui/dropdown-menu";
import { PagedTable } from "@/components/ui/paged-table";
import type { MarketingCopy } from "./copy";
import { MemberCardDrawer, benefitLabels } from "./member-card-drawer";

const useCardStatusMap = (c: MarketingCopy): StatusMap<MemberCardStatus> => ({
  DRAFT: { label: c.mcDraft, tone: "muted" },
  ACTIVE: { label: c.mcActive, tone: "success" },
  PAUSED: { label: c.mcPaused, tone: "warning" },
  ENDED: { label: c.mcEnded, tone: "muted" },
});

export function MemberTab({ c, canEdit }: { c: MarketingCopy; canEdit: boolean }) {
  const qc = useQueryClient();
  const { t } = useI18n();
  const { confirm, dialog } = useConfirm();
  const statusMap = useCardStatusMap(c);
  const benefitLabel = benefitLabels(c);
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [viewing, setViewing] = useState<MemberCard | null>(null);
  /** card 为 null = 新建 */
  const [editing, setEditing] = useState<{ card: MemberCard | null } | null>(null);

  const q = { keyword, status, page, size };
  const list = useQuery({ queryKey: ["member-cards", q], queryFn: () => api.listMemberCards(q) });

  const setStatusMut = useMutation({
    mutationFn: (v: { cardNo: string; status: MemberCardStatus }) => api.setMemberCardStatus(v.cardNo, v.status),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ["member-cards"] }); notify.success(c.toastCardStatus); },
  });
  const toLabel: Record<MemberCardStatus, string> = {
    DRAFT: c.mcDraft, ACTIVE: c.cardToActive, PAUSED: c.cardToPaused, ENDED: c.cardToEnded,
  };
  const askStatus = (m: MemberCard, to: MemberCardStatus) => void confirm({
    title: fill(c.cardStatusTitle, { action: toLabel[to], name: m.name }),
    // 停售是终态，要重新开卖只能新建一张
    desc: to === "ENDED" ? c.cardEndedDesc : m.cardNo,
    danger: to !== "ACTIVE", confirmText: toLabel[to],
    action: () => setStatusMut.mutateAsync({ cardNo: m.cardNo, status: to }),
  });

  /**
   * 权益值的展示口径四类各不相同，所以不能统一渲染成一个数字。
   *
   * 折扣尤其要小心：中文说「95 折」，英文说的是**折掉多少**（5% off）——
   * 同一个 9500 在两种语言里是两个数。所以两个参数都传给文案表，各自的模板挑自己要的那个。
   */
  const benefitText = (b: Benefit) =>
    b.kind === "DISCOUNT" ? fill(c.bvDiscount, { zhe: b.value / 1000, off: bpToPercent(10000 - b.value) })
      : b.kind === "POINTS_BOOST" ? fill(c.bvPoints, { n: b.value / 10000 })
        : b.kind === "FREE_SHIPPING" ? fill(c.bvFreeShipping, { n: b.value })
          : fill(c.bvCouponPack, { n: b.value });

  const columns: Column<MemberCard>[] = [
    { header: c.colCardNo, cell: (m) => m.cardNo, numeric: true, align: "start" },
    { header: c.colCardName, cell: (m) => m.name },
    { header: c.colLevel, cell: (m) => m.level, numeric: true },
    { header: c.colPrice, cell: (m) => fill(c.perMonth, { amount: money(m.priceMonthly) }), numeric: true },
    {
      header: c.colBenefits,
      cell: (m) => (
        <div className="flex flex-wrap gap-1">
          {m.benefits.map((b) => (
            <Badge key={b.kind} tone="info">{benefitLabel[b.kind]} {benefitText(b)}</Badge>
          ))}
        </div>
      ),
    },
    {
      header: c.colHolders,
      // 持卡人数是"这张卡还能不能改"的唯一依据，不是灰数字
      cell: (m) => (m.holderCount > 0 ? <Badge tone="warning">{fill(c.holderCount, { n: m.holderCount })}</Badge> : <span className="text-muted-foreground">{fill(c.holderCount, { n: 0 })}</span>),
      numeric: true,
    },
    { header: c.colCardStatus, cell: (m) => <StatusBadge map={statusMap} value={m.status} /> },
    { header: c.colUpdatedAt, cell: (m) => `${fmtTime(m.updatedAt)} · ${m.updatedBy}` },
    {
      header: c.colActions,
      cell: (m) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setViewing(m)}>{t("common.detail")}</Button>
          {canEdit && <Button size="sm" variant="ghost" onClick={() => setEditing({ card: m })}>{c.actionEditCard}</Button>}
          {/* 只出状态机允许的下一步，不出点了必报错的按钮 */}
          <RowActions actions={MEMBER_CARD_TRANSITIONS[m.status].map((to) => canEdit && {
            label: toLabel[to], danger: to !== "ACTIVE", onSelect: () => askStatus(m, to),
          })} />
        </div>
      ),
    },
  ];

  return (
    <>
      <HelpNote className="mb-3">{fill(c.memberNotice, { zhe: MIN_MEMBER_DISCOUNT / 1000, off: bpToPercent(10000 - MIN_MEMBER_DISCOUNT) })}</HelpNote>
      <Toolbar
        search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchCard}
        onAdd={() => setEditing({ card: null })}
        addLabel={c.actionNewCard} canAdd={canEdit}
      >
        <FilterSelect aria-label={c.filterCardStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }}
          options={statusMap} allLabel={c.filterCardStatusAll} />
      </Toolbar>
      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(m) => m.cardNo}
        empty={c.emptyCard}
      />

      <Drawer
        open={!!viewing} onOpenChange={(o) => !o && setViewing(null)}
        title={viewing?.name ?? ""} desc={viewing?.cardNo} width="w-[560px]"
      >
        {viewing && (
          <>
            <DrawerSection first title={c.secCardBasic}>
              <FieldGrid>
                <Field className="mb-3" label={c.colCardStatus}><StatusBadge map={statusMap} value={viewing.status} /></Field>
                <Field className="mb-3" label={c.colLevel}>{viewing.level}</Field>
                <Field className="mb-3" label={c.colPrice}>{fill(c.perMonth, { amount: money(viewing.priceMonthly) })}</Field>
                <Field className="mb-3" label={c.colHolders}>{fill(c.holderCount, { n: viewing.holderCount })}</Field>
                <Field className="mb-3" label={c.colUpdatedAt}>{fmtTime(viewing.updatedAt)} · {viewing.updatedBy}</Field>
              </FieldGrid>
            </DrawerSection>
            <DrawerSection title={c.secBenefits}>
              {viewing.benefits.map((b) => (
                <Field key={b.kind} className="mb-3" label={benefitLabel[b.kind]}>
                  {benefitText(b)}{b.couponNo ? ` · ${b.couponNo}` : ""}
                </Field>
              ))}
            </DrawerSection>
          </>
        )}
      </Drawer>

      {editing && <MemberCardDrawer c={c} card={editing.card} onClose={() => setEditing(null)} />}
      {dialog}
    </>
  );
}
