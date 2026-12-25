// @vitest-environment happy-dom
// 营销 / 消息 / 拼团 / 会员：审批、资金、危险动作都是「打开弹窗不提交，确认才提交」，且参数与拆分前一致。
import { act, createElement as h, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

const api = vi.hoisted(() => ({
  listOpsPromoActivities: vi.fn(), listOpsPromoCoupons: vi.fn(), stopOpsActivity: vi.fn(),
  listPlatformActivities: vi.fn(), savePlatformActivity: vi.fn(), listEnrollments: vi.fn(), reviewEnrollment: vi.fn(),
  listCoupons: vi.fn(), issueCoupon: vi.fn(), setCouponBudget: vi.fn(), setCouponStatus: vi.fn(),
  listMemberCards: vi.fn(), setMemberCardStatus: vi.fn(),
  listTickets: vi.fn(), assignTicket: vi.fn(), addProxyAction: vi.fn(), closeTicket: vi.fn(),
  listPushTasks: vi.fn(), cancelPushTask: vi.fn(),
  listNotifyChannels: vi.fn(), listChannelRegistry: vi.fn(), setChannelEnabled: vi.fn(), getDefaultLang: vi.fn(),
  listGroupCampaigns: vi.fn(), auditGroupCampaign: vi.fn(), listQuotes: vi.fn(), changeQuotePrice: vi.fn(), markQuoteBreached: vi.fn(),
  listOpsMembers: vi.fn(), getOpsPerson: vi.fn(), revealMemberPhone: vi.fn(),
}));
vi.mock("@/lib/api", () => ({ api }));
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/i18n", () => ({
  useI18n: () => ({ locale: "zh", t: (k: string) => k }), useT: () => (k: string) => k, translate: (_: string, k: string) => k,
}));
vi.mock("@/lib/use-copy", async (orig) => ({ ...(await orig<object>()), useCopy: (x: { zh: unknown }) => x.zh }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn(), retractError: vi.fn() } }));
vi.mock("@/lib/use-page-tab", async () => {
  const { useState } = await import("react");
  return {
    useNavTabs: (_: string, keys: string[]) => keys.map((key) => ({ key, label: key })),
    usePageTab: (tabs: { key: string }[], onSwitch?: () => void) => {
      const [tab, set] = useState(tabs[0].key);
      return [tab, (k: string) => { set(k); onSwitch?.(); }];
    },
  };
});

import { MARKETING_COPY } from "@/app/marketing/copy";
import { MESSAGES_COPY } from "@/app/messages/copy";
import { GROUPS_COPY } from "@/app/groups/copy";
import { MEMBERS_COPY } from "@/app/members/copy";
import { ExposureTab } from "@/app/marketing/exposure-tab";
import { PlatformTab } from "@/app/marketing/platform-tab";
import { PlatformAuditTab } from "@/app/marketing/platform-audit-tab";
import { CouponsTab } from "@/app/marketing/coupons-tab";
import { CampaignsTab as MerchantCampaignsTab } from "@/app/marketing/campaigns-tab";
import { MemberTab } from "@/app/marketing/member-tab";
import { TicketsTab } from "@/app/messages/tickets-tab";
import { BroadcastTab } from "@/app/messages/broadcast-tab";
import { ChannelOverviewTab } from "@/app/messages/channel-overview-tab";
import { CampaignsTab } from "@/app/groups/campaigns-tab";
import { QuotesTab } from "@/app/groups/quotes-tab";
import MembersPage from "@/app/members/page";

const mk = MARKETING_COPY.zh, ms = MESSAGES_COPY.zh, gr = GROUPS_COPY.zh, mb = MEMBERS_COPY.zh;
const paged = (...records: unknown[]) => ({ records, total: records.length, page: 1, size: 20 });
let host: HTMLDivElement, root: Root, client: QueryClient;

beforeEach(() => {
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  Object.values(api).forEach((f) => f.mockReset());
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
async function render(node: ReactNode) {
  await act(async () => root.render(h(QueryClientProvider, { client }, node)));
  await settle();
}
const dialogs = () => [...document.querySelectorAll<HTMLElement>('[role="dialog"]')];
const top = () => dialogs().at(-1)!;
const find = (scope: ParentNode, text: string) => {
  const b = [...scope.querySelectorAll<HTMLButtonElement>("button")].find((x) => x.textContent?.trim() === text);
  if (!b) throw new Error(`no button: ${text}`);
  return b;
};
async function click(scope: ParentNode, text: string) { await act(async () => find(scope, text).click()); await settle(); }
/** 打开第一行的「更多」并点一项 */
async function menu(text: string) {
  const trigger = host.querySelector<HTMLElement>('[aria-label="common.more"]')!;
  await act(async () => { trigger.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })); });
  const item = [...document.querySelectorAll<HTMLElement>('[role="menuitem"]')].find((x) => x.textContent?.trim() === text);
  if (!item) throw new Error(`no menu item: ${text}`);
  await act(async () => item.click());
  await settle();
}
async function type(el: Element, value: string) {
  const proto = el.tagName === "TEXTAREA" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  await act(async () => {
    Object.getOwnPropertyDescriptor(proto, "value")!.set!.call(el, value);
    el.dispatchEvent(new Event("input", { bubbles: true }));
  });
}

it("强制停止商家活动：理由不足四个字不提交，够了才提交", async () => {
  api.listOpsPromoActivities.mockResolvedValue([{ activityNo: "A1", name: "活动", entityName: "店", scheduleType: "ALWAYS", quota: null, audienceCount: 0, flags: [], status: "RUNNING" }]);
  api.stopOpsActivity.mockResolvedValue({});
  await render(h(ExposureTab, { c: mk, kind: "activities", canStop: true }));
  await menu(mk.exposureStop);
  expect(find(top(), mk.exposureStop).disabled).toBe(true);
  await type(top().querySelector("input")!, "太短");
  await click(top(), mk.exposureStop);
  expect(api.stopOpsActivity).not.toHaveBeenCalled();
  expect(dialogs()).toHaveLength(1);
  await type(top().querySelector("input")!, "长期无上限");
  await click(top(), mk.exposureStop);
  expect(api.stopOpsActivity).toHaveBeenCalledExactlyOnceWith("A1", "长期无上限");
  expect(dialogs()).toHaveLength(0);
});

it("报名审核：通过要确认，驳回要写理由，各提交各的", async () => {
  api.listPlatformActivities.mockResolvedValue([{ activityNo: "P1", name: "平台活动", status: "RUNNING", budgetMinor: null, reservedMinor: 0 }]);
  api.listEnrollments.mockResolvedValue([{ enrollmentNo: "E1", entityNo: "N1", merchantName: "店", goodsNos: [], quota: 1, platformMaxMinor: 1000, rating: 5, status: "SUBMITTED" }]);
  api.reviewEnrollment.mockResolvedValue({});
  await render(h(PlatformAuditTab, { c: mk, canReview: true }));
  await click(host, mk.auditPass);
  expect(api.reviewEnrollment).not.toHaveBeenCalled();
  await click(top(), mk.auditPass);
  expect(api.reviewEnrollment).toHaveBeenLastCalledWith("E1", true, undefined);
  await menu(mk.auditReject);
  expect(find(top(), mk.auditReject).disabled).toBe(true);
  await type(top().querySelector("input")!, "类目不符");
  await click(top(), mk.auditReject);
  expect(api.reviewEnrollment).toHaveBeenLastCalledWith("E1", false, "类目不符");
  expect(api.reviewEnrollment).toHaveBeenCalledTimes(2);
});

const platformRow = {
  activityNo: "P1", documentNo: "D1", name: "周年庆", status: "DRAFT", triggerType: "AMOUNT", triggerAmountMinor: 9900, triggerQty: null,
  benefitAmountMinor: 2000, startAt: new Date("2026-12-01T00:00:00").getTime(), endAt: new Date("2026-12-10T23:59:59").getTime(),
  enrollDeadline: new Date("2026-11-20T23:59:59").getTime(), platformShareBp: 5000, budgetMinor: 5000000, reservedMinor: 0,
  submitted: 0, approved: 0, rejected: 0, enrollRule: { minRating: 4.5, noViolation: true, categoryNos: ["C1"], cityCodes: [] },
};
const platformDraft = {
  activityNo: "P1", name: "周年庆", triggerType: "AMOUNT", triggerAmountMinor: 9900, triggerQty: null, benefitAmountMinor: 2000,
  startAt: platformRow.startAt, endAt: platformRow.endAt, enrollDeadline: platformRow.enrollDeadline,
  platformShareBp: 5000, budgetMinor: 5000000, enrollRule: platformRow.enrollRule,
};
it("平台活动：草稿抽屉只存草稿，发布单独确认且带上整份规则", async () => {
  api.listPlatformActivities.mockResolvedValue([platformRow]);
  api.savePlatformActivity.mockResolvedValue({});
  await render(h(PlatformTab, { c: mk, canEdit: true }));
  await click(host, mk.actionEdit);
  expect([...top().querySelectorAll("button")].some((b) => b.textContent === mk.platformPublish)).toBe(false);
  await click(top(), mk.platformSaveDraft);
  expect(api.savePlatformActivity).toHaveBeenLastCalledWith({ ...platformDraft, publish: false });
  await click(host, mk.platformPublish);
  expect(api.savePlatformActivity).toHaveBeenCalledTimes(1);
  await click(top(), mk.platformPublish);
  expect(api.savePlatformActivity).toHaveBeenLastCalledWith({ ...platformDraft, publish: true });
});
it("平台活动发布后只放开报名截止与预算", async () => {
  api.listPlatformActivities.mockResolvedValue([{ ...platformRow, status: "RUNNING" }]);
  api.savePlatformActivity.mockResolvedValue({});
  await render(h(PlatformTab, { c: mk, canEdit: true }));
  await click(host, mk.platformAdjust);
  expect([...top().querySelectorAll("input")].map((x) => x.id)).toEqual(["pa-dl", "pa-budget"]);
  await type(top().querySelector("#pa-budget")!, "60000");
  await click(top(), mk.save);
  expect(api.savePlatformActivity).toHaveBeenCalledExactlyOnceWith({ ...platformDraft, budgetMinor: 6000000, publish: true });
});

const coupon = {
  couponNo: "CP1", documentNo: "D1", name: "券", type: "FULL_CUT", value: 500, threshold: 0, budget: 10000, issuedAmount: 0, issued: 0, redeemed: 0,
  totalCount: 10, perUserLimit: 1, maxDiscountMinor: 0, validFrom: 0, validTo: 0, status: "ACTIVE",
};
it("券：发券、改预算、暂停各一个弹窗，内部券号不变", async () => {
  api.listCoupons.mockResolvedValue(paged(coupon));
  api.issueCoupon.mockResolvedValue({ count: 2, amount: 1000 });
  api.setCouponBudget.mockResolvedValue({}); api.setCouponStatus.mockResolvedValue({});
  await render(h(CouponsTab, { c: mk, canEdit: true, canIssue: true }));
  await click(host, mk.btnIssue);
  expect(find(top(), mk.btnConfirmIssue).disabled).toBe(true);
  expect(top().querySelector("select")).toBeNull(); // 只能发给单个用户，没有发放对象可选
  await type(top().querySelector("#iss-user")!, " U1 ");
  await type(top().querySelector("#iss-count")!, "2");
  expect(api.issueCoupon).not.toHaveBeenCalled();
  await click(top(), mk.btnConfirmIssue);
  expect(api.issueCoupon).toHaveBeenCalledExactlyOnceWith({ couponNo: "CP1", target: "SINGLE_USER", targetDesc: mk.targetSingleUser, userNo: "U1", count: 2 });
  await menu(mk.budgetTitle);
  await type(top().querySelector("#bud")!, "200");
  await click(top(), mk.save);
  expect(api.setCouponBudget).toHaveBeenCalledExactlyOnceWith("CP1", 20000);
  await menu(mk.btnPause);
  await type(top().querySelector("input")!, "面额有误");
  expect(api.setCouponStatus).not.toHaveBeenCalled();
  await click(top(), "confirm.ok");
  expect(api.setCouponStatus).toHaveBeenCalledExactlyOnceWith("CP1", "PAUSED", "面额有误");
});
it("券：已归档的不能启用、发券、改预算，只剩恢复", async () => {
  for (const status of ["DRAFT", "ACTIVE", "PAUSED"]) {
    api.listCoupons.mockResolvedValue(paged({ ...coupon, status, archivedAt: 1 }));
    await render(h(CouponsTab, { key: status, c: mk, canEdit: true, canIssue: true }));
    const labels = [...host.querySelectorAll("tbody button")].map((b) => b.textContent);
    for (const label of [mk.btnActivate, mk.btnIssue, mk.btnResume]) expect(labels).not.toContain(label);
    expect(host.querySelector<HTMLButtonElement>(`tbody button[title="${mk.budgetTitle}"]`)!.disabled).toBe(true);
  }
});
it("商家活动读新模型：只有进行中与暂停的能强制停止，原因不足四个字不提交", async () => {
  api.listOpsPromoActivities.mockResolvedValue([
    { activityNo: "A1", documentNo: "PT1", name: "满减", entityNo: "M1", entityName: "店", triggerType: "AMOUNT", benefitType: "CUT", scheduleType: "ONE_OFF", quota: null, quotaUsed: 0, audienceCount: 0, flags: [], status: "RUNNING", startAt: 0, endAt: 0, goodsCount: 0, categoryCount: 0 },
    { activityNo: "A2", documentNo: "PT2", name: "已结束的", entityNo: "M1", entityName: "店", triggerType: "GOODS", benefitType: "PRICE", scheduleType: "ONE_OFF", quota: null, quotaUsed: 0, audienceCount: 0, flags: [], status: "ENDED", startAt: 0, endAt: 0, goodsCount: 2, categoryCount: 0 },
  ]);
  api.stopOpsActivity.mockResolvedValue({});
  await render(h(MerchantCampaignsTab, { c: mk, canStop: true }));
  expect(host.textContent).toContain(mk.scopeAllGoods);
  expect(host.textContent).toContain(mk.scopeGoodsCount.replace("{n}", "2"));
  // 两行里只有进行中的那一行有「更多」：已结束的没有「停」这回事
  expect(host.querySelectorAll('[aria-label="common.more"]')).toHaveLength(1);
  await menu(mk.exposureStop);
  await type(top().querySelector("input")!, "太短");
  await click(top(), mk.exposureStop);
  expect(api.stopOpsActivity).not.toHaveBeenCalled();
  await type(top().querySelector("input")!, "规则写错了");
  await click(top(), mk.exposureStop);
  expect(api.stopOpsActivity).toHaveBeenCalledExactlyOnceWith("A1", "规则写错了");
});
it("会员卡：详情只读，停售要确认", async () => {
  api.listMemberCards.mockResolvedValue(paged({ cardNo: "K1", name: "金卡", level: 1, priceMonthly: 900, benefits: [{ kind: "FREE_SHIPPING", value: 1 }], holderCount: 3, status: "ACTIVE", updatedAt: "2026-12-01T00:00:00Z", updatedBy: "ops" }));
  api.setMemberCardStatus.mockResolvedValue({});
  await render(h(MemberTab, { c: mk, canEdit: true }));
  await click(host, "common.detail");
  expect(top().querySelectorAll("input,select,textarea")).toHaveLength(0);
  await act(async () => top().querySelector<HTMLButtonElement>("button")!.click());
  await menu(mk.cardToEnded);
  expect(top().textContent).toContain(mk.cardEndedDesc);
  expect(api.setMemberCardStatus).not.toHaveBeenCalled();
  await click(top(), mk.cardToEnded);
  expect(api.setMemberCardStatus).toHaveBeenCalledExactlyOnceWith("K1", "ENDED");
});

it("工单：详情没有输入框；分派、留痕、关闭各自提交", async () => {
  const ticket = { ticketNo: "T1", title: "退款", userNickname: "甲", source: "C_USER", status: "PENDING", proxyActions: [] };
  api.listTickets.mockResolvedValue(paged(ticket));
  api.assignTicket.mockResolvedValue({ ...ticket, status: "ASSIGNED", assignee: "cs02" });
  api.addProxyAction.mockResolvedValue({ ...ticket, status: "ASSIGNED", assignee: "cs02", proxyActions: ["代客改址"] });
  api.closeTicket.mockResolvedValue({ ...ticket, status: "CLOSED" });
  await render(h(TicketsTab, { c: ms, canHandle: true }));
  await click(host, ms.actionView);
  const detail = top();
  expect(detail.querySelectorAll("input,select,textarea")).toHaveLength(0);
  await click(detail, ms.btnAssign);
  expect(find(top(), ms.btnAssign).disabled).toBe(true);
  await type(top().querySelector("#tk-assignee")!, "cs02");
  expect(api.assignTicket).not.toHaveBeenCalled();
  await click(top(), ms.btnAssign);
  expect(api.assignTicket).toHaveBeenCalledExactlyOnceWith("T1", "cs02");
  expect(detail.textContent).toContain("cs02");
  await click(detail, ms.fieldProxy);
  await type(top().querySelector("textarea")!, "代客改址");
  await click(top(), ms.btnLogProxy);
  expect(api.addProxyAction).toHaveBeenCalledExactlyOnceWith("T1", "代客改址");
  expect(detail.textContent).toContain("代客改址");
  await click(detail, ms.btnCloseTicket);
  expect(api.closeTicket).not.toHaveBeenCalled();
  await click(top(), ms.btnCloseTicket);
  expect(api.closeTicket).toHaveBeenCalledExactlyOnceWith("T1");
  expect(dialogs()).toHaveLength(0);
});
it("取消广播、停用渠道都要先确认", async () => {
  api.listPushTasks.mockResolvedValue(paged({ taskNo: "B1", name: "预热", audienceType: "ALL_STAFF", status: "QUEUED", sentCount: 0, estimatedCount: 9 }));
  api.cancelPushTask.mockResolvedValue({});
  await render(h(BroadcastTab, { c: ms }));
  await menu(ms.bcCancelOk);
  expect(api.cancelPushTask).not.toHaveBeenCalled();
  await click(top(), ms.bcCancelOk);
  expect(api.cancelPushTask).toHaveBeenCalledExactlyOnceWith("B1");

  api.listNotifyChannels.mockResolvedValue([]); api.getDefaultLang.mockResolvedValue({ lang: "zh-CN", options: ["zh-CN"] });
  api.listChannelRegistry.mockResolvedValue([{ channelNo: "N1", channelType: "SMS", provider: "X", scope: "PLATFORM", status: "READY", missingCreds: [], locked: false, enabled: true }]);
  api.setChannelEnabled.mockResolvedValue({});
  await render(h(ChannelOverviewTab, { c: ms }));
  await click(host, ms.crDisable);
  expect(api.setChannelEnabled).not.toHaveBeenCalled();
  await click(top(), ms.crDisable);
  expect(api.setChannelEnabled).toHaveBeenCalledExactlyOnceWith("N1", false);
});

it("团审核：详情只读，通过与驳回分开确认", async () => {
  const g = { groupNo: "G1", merchantName: "店", skuTitle: "米", originPrice: 1000, groupPrice: 800, minCount: 2, joined: 0, endAt: "2026-12-30T00:00:00Z", status: "PENDING" };
  api.listGroupCampaigns.mockResolvedValue(paged(g));
  api.auditGroupCampaign.mockResolvedValue({ ...g, status: "OPEN" });
  await render(h(CampaignsTab, { c: gr, canAudit: true }));
  await click(host, "common.detail");
  expect(top().querySelectorAll("input,select,textarea")).toHaveLength(0);
  await click(top(), gr.btnPass);
  expect(api.auditGroupCampaign).not.toHaveBeenCalled();
  await click(top(), gr.btnPass);
  expect(api.auditGroupCampaign).toHaveBeenLastCalledWith("G1", true, undefined);
  await menu(gr.btnReject);
  expect(find(top(), gr.btnReject).disabled).toBe(true);
  await type(top().querySelector("input")!, "价格虚高");
  await click(top(), gr.btnReject);
  expect(api.auditGroupCampaign).toHaveBeenLastCalledWith("G1", false, "价格虚高");
});
it("平台改价要理由；记毁约要写事实", async () => {
  api.listQuotes.mockResolvedValue(paged({ quoteNo: "Q1", demandTitle: "米", merchantName: "店", price: 1000, minQty: 1, priceChanges: 0, validTo: "2026-12-30T00:00:00Z", breached: false }));
  api.changeQuotePrice.mockResolvedValue({ priceChanges: 1 }); api.markQuoteBreached.mockResolvedValue({});
  await render(h(QuotesTab, { c: gr, canManage: true }));
  await click(host, gr.actionChangePrice);
  await type(top().querySelector("#qt-price")!, "8.88");
  expect(find(top(), gr.confirmChangePrice).disabled).toBe(true);
  await type(top().querySelector("#qt-reason")!, " 协商降价 ");
  await click(top(), gr.confirmChangePrice);
  expect(api.changeQuotePrice).toHaveBeenCalledExactlyOnceWith("Q1", 888, "协商降价");
  await menu(gr.actionBreach);
  expect(api.markQuoteBreached).not.toHaveBeenCalled();
  // 后端要求写事实，空着不给提交
  expect(find(top(), gr.confirmBreachOk).disabled).toBe(true);
  await type(top().querySelector("input,textarea")!, "接单后不发货");
  await click(top(), gr.confirmBreachOk);
  expect(api.markQuoteBreached).toHaveBeenCalledExactlyOnceWith("Q1", "接单后不发货");
});

it("名单点会员带着人档号进人档；看完整号要四个字以上的理由", async () => {
  const m = { memberNo: "M1", personNo: "PS1", phoneTail: "1234", entityName: "店", orderCount: 1, totalSpentMinor: 100, joinedAt: "2026-12-01T00:00:00Z", status: "ACTIVE" };
  api.listOpsMembers.mockResolvedValue(paged(m));
  api.getOpsPerson.mockResolvedValue({ personNo: "PS1", phoneTail: "1234", userNo: null, memberships: [m] });
  api.revealMemberPhone.mockResolvedValue({ phone: "13800001234" });
  await render(h(MembersPage));
  await click(host, "···1234");
  expect(api.getOpsPerson).toHaveBeenCalledWith("PS1");
  await click(host, mb.reveal);
  await type(top().querySelector("input")!, "核对");
  await click(top(), "confirm.ok");
  expect(api.revealMemberPhone).not.toHaveBeenCalled();
  await type(top().querySelector("input")!, "客诉核对身份");
  await click(top(), "confirm.ok");
  expect(api.revealMemberPhone).toHaveBeenCalledExactlyOnceWith("PS1", "客诉核对身份");
});
