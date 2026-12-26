// @vitest-environment happy-dom
// 运营端任务清单 B 组：每条钉住「点得动、点了是对的」。
import { act, createElement as h, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi, type Mock } from "vitest";

const s = vi.hoisted(() => ({
  data: {} as Record<string, unknown>, fns: {} as Record<string, Mock>, query: "", replace: vi.fn(),
  opskit: {} as Record<string, Mock>, pay: {} as Record<string, Record<string, Mock>>,
}));
vi.mock("@/lib/api", () => ({
  IS_MOCK: false,
  api: new Proxy({}, { get: (_t, k: string) => (s.fns[k] ??= vi.fn(async () => s.data[k] ?? { records: [], total: 0 })) }),
}));
vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(s.query), usePathname: () => "/x",
  useRouter: () => ({ replace: s.replace, push: vi.fn() }),
}));
vi.mock("@/lib/i18n", () => ({ useI18n: () => ({ locale: "zh", t: (k: string) => k }), useT: () => (k: string) => k }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn(), info: vi.fn(), retractError: vi.fn() } }));
vi.mock("@/app/approvals/_kit", async (orig) => ({ ...(await orig<object>()), useOpsKit: () => s.opskit }));
vi.mock("@/app/communities/apply-map", () => ({ ApplyMap: () => null }));
vi.mock("@/app/communities/region-suggest", () => ({ RegionSuggest: () => null }));
vi.mock("@/app/communities/region-chooser", () => ({
  RegionChooser: ({ value, onChange }: { value?: string; onChange: (r: null) => void }) => h("button", { onClick: () => onChange(null) }, `region:${value}`),
}));

import ApprovalDetailPage from "@/app/approvals/detail/page";
import { APPROVALS_COPY } from "@/app/approvals/copy";
import { ApplyApproveDialog } from "@/app/communities/apply-decide-dialogs";
import { BuildingDialog } from "@/app/communities/building-dialog";
import { COMMUNITIES_COPY } from "@/app/communities/copy";
import EInvoiceRequestsPage from "@/app/e-invoices/requests/page";
import { E_INVOICE_COPY } from "@/app/e-invoices/copy";
import { DemandsTab } from "@/app/groups/demands-tab";
import { GROUPS_COPY } from "@/app/groups/copy";
import { BanTab } from "@/app/merchants/ban-tab";
import { MERCHANTS_COPY } from "@/app/merchants/copy";
import { MerchantListTab } from "@/app/merchants/merchant-list-tab";
import { allAccounts } from "@/app/payment-center/channel-bills-tab";
import { slicePage } from "@/app/payment-center/shared";
import { ReviewTab } from "@/app/reviews/review-tab";
import { REVIEWS_COPY } from "@/app/reviews/copy";
import { client as http } from "@/lib/api/http-client";
import { groupHttp } from "@/lib/api/https/group";
import type { CommunityApply, Coupon } from "@/lib/types";

let host: HTMLDivElement, root: Root, client: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  s.data = {}; s.fns = {}; s.query = ""; s.opskit = {}; s.replace.mockReset();
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); vi.restoreAllMocks(); });

const tick = (ms: number) => act(async () => { await new Promise((r) => setTimeout(r, ms)); });
/** 先等一拍，再等到查询与提交都落定：只等固定毫秒数，机器一忙就偶发失败。封顶 1 秒，留给故意不落定的用例。 */
const settle = async (ms = 20) => {
  await tick(ms);
  for (let i = 0; i < 50 && client.isFetching() + client.isMutating() > 0; i++) await tick(20);
  await tick(0);
};
async function render(node: ReactNode) {
  await act(async () => root.render(h(QueryClientProvider, { client }, node)));
  await settle();
}
const top = () => [...document.querySelectorAll('[role="dialog"]')].at(-1)!;
const btn = (label: string, within: ParentNode = document) =>
  [...within.querySelectorAll("button")].filter((b) => b.textContent === label).at(-1);
async function click(label: string, within?: ParentNode) { await act(async () => btn(label, within)!.click()); await settle(); }
async function set(el: Element, value: string) {
  const sel = el.tagName === "SELECT";
  const proto = sel ? HTMLSelectElement.prototype : el.tagName === "TEXTAREA" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  await act(async () => {
    Object.getOwnPropertyDescriptor(proto, "value")!.set!.call(el, value);
    el.dispatchEvent(new Event(sel ? "change" : "input", { bubbles: true }));
  });
}
async function openMenu() {
  await act(async () => host.querySelector('tbody button[aria-haspopup="menu"]')!
    .dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })));
  return [...document.querySelectorAll<HTMLElement>('[role="menuitem"]')];
}
/** 可搜索下拉：点开、（可选）搜、点中那一条 */
async function pick(triggerId: string, value: string, keyword?: string) {
  await act(async () => document.querySelector<HTMLElement>(`#${triggerId}`)!.click());
  await settle();
  if (keyword) { await set(document.querySelector('input[role="combobox"]')!, keyword); await settle(350); await settle(); }
  await act(async () => document.querySelector<HTMLElement>(`[role="option"][data-value="${value}"]`)!.click());
  await settle();
}
const paged = (...records: object[]) => ({ records, total: records.length });

describe("B1 求团指派", () => {
  const g = GROUPS_COPY.zh;
  it("后端字段换成页面字段，状态原样", async () => {
    vi.spyOn(http, "get").mockResolvedValue({ records: [{ requestNo: "RQ1", title: "米", initiatorNickname: "王", pickupNo: "P1", pickupName: "阳光里", interestedCount: 9, status: "QUOTED", quotes: [{}, {}], createdAt: 5 }], total: 1, page: 1, size: 20 });
    const p = await groupHttp.listDemands({ keyword: "米" });
    expect(p.total).toBe(1);
    expect(p.records).toEqual([{ demandNo: "RQ1", title: "米", initiatorNickname: "王", pickupNo: "P1", pickupName: "阳光里", plusOneCount: 9, status: "QUOTED", quoteCount: 2, createdAt: 5 }]);
  });
  it("商家必须自己选，有效期送天数；已选定报价的不能指派", async () => {
    const d = { title: "米", initiatorNickname: "王", pickupNo: "P1", pickupName: "阳光里", plusOneCount: 9, quoteCount: 0, createdAt: 5 };
    s.data.listDemands = paged({ ...d, demandNo: "RQ1", status: "COLLECTING" }, { ...d, demandNo: "RQ2", status: "LOCKED" });
    s.data.listMerchants = paged({ merchantNo: "M1", name: "店" });
    await render(h(DemandsTab, { c: g, canAssign: true }));
    expect([...host.querySelectorAll("button")].filter((b) => b.textContent === g.actionAssign)).toHaveLength(1);
    await click(g.actionAssign);
    await set(top().querySelector("#as-price")!, "8.8");
    expect(btn(g.btnConfirmAssign)!.disabled).toBe(true);
    await pick("as-merchant", "M1");
    await set(top().querySelector("#as-days")!, "0");
    expect(btn(g.btnConfirmAssign)!.disabled).toBe(true);
    await set(top().querySelector("#as-days")!, "3");
    await click(g.btnConfirmAssign);
    expect(s.fns.assignQuote).toHaveBeenCalledExactlyOnceWith({ demandNo: "RQ1", merchantNo: "M1", price: 880, minQty: 10, validDays: 3 });
  });
});

it("B2 已通过的评价能下架、不再出「通过」；已下架的能恢复", async () => {
  const r = REVIEWS_COPY.zh;
  const row = { reviewNo: "RV1", merchantName: "店", score: 1, content: "差", imageCount: 0, riskFlags: [], createdAt: 1, status: "PASSED" };
  s.data.listReviews = paged(row);
  await render(h(ReviewTab, { c: r, canAudit: true }));
  expect(btn(r.btnPass, host)).toBeUndefined();
  expect((await openMenu()).map((x) => x.textContent)).toEqual([r.btnTakeDown]);
  s.data.listReviews = paged({ ...row, status: "REJECTED" });
  await act(async () => { await client.invalidateQueries(); });
  await settle();
  expect(btn(r.btnPass, host)).toBeDefined();
  expect(host.querySelector('tbody button[aria-haspopup="menu"]')).toBeNull();
});

it("B4 违规：类型送后端并回第 1 页；商家只列前 8 家时写明总数；封禁的单独查", async () => {
  const m = MERCHANTS_COPY.zh;
  s.fns.listMerchants = vi.fn(async (q: { status?: string }) => q.status === "SUSPENDED"
    ? paged({ merchantNo: "M99", name: "封禁店", status: "SUSPENDED" })
    : { records: [{ merchantNo: "M1", name: "店", status: "ACTIVE" }], total: 30 });
  s.data.listViolations = { records: [{ violationNo: "V1", merchantNo: "M1", merchantName: "店", type: "BREACH", action: "WARN", detail: "x", at: 1, operator: "a" }], total: 45 };
  await render(h(BanTab, { c: m, canBan: true }));
  expect(host.textContent).toContain("共 30 家符合");
  expect(host.textContent).toContain("封禁店");
  await set(host.querySelector(`select[aria-label="${m.filterViolationType}"]`)!, "BREACH");
  await settle();
  expect(s.fns.listViolations.mock.lastCall![0]).toMatchObject({ type: "BREACH", page: 1 });
});

describe("B5 / B6 开通代办", () => {
  const e = E_INVOICE_COPY.zh;
  const req = { requestNo: "R1", status: "PROCESSING", entityNo: "E1", storeNo: "S1", channelCode: "X", regimeCode: "TW" };
  it("能翻页，保留筛选", async () => {
    s.query = "status=PROCESSING";
    s.data.eInvoiceChannelRequests = { records: [req], total: 41 };
    await render(h(EInvoiceRequestsPage));
    await click("common.nextPage");
    expect(s.replace).toHaveBeenCalledWith("/e-invoices/requests?status=PROCESSING&page=2");
  });
  it("账户没取到不能建；别的税制的版本号不拿来用", async () => {
    s.data.eInvoiceChannelRequests = { records: [req], total: 1 };
    let give!: (v: unknown) => void;
    s.fns.eInvoiceChannelAccounts = vi.fn(() => new Promise((r) => { give = r; }));
    await render(h(EInvoiceRequestsPage));
    await click(e.reqOpen);
    expect(btn(e.createAccount)!.disabled).toBe(true);
    await act(async () => give({ routes: [{ regimeCode: "MY", routeVersion: 7 }], accounts: [{ accountNo: "A1", channelCode: "X", status: "ACTIVE" }] }));
    await settle();
    expect(btn(e.createAccount)!.disabled).toBe(false);
    expect(host.textContent).toContain(e.routeNone);
    const form = btn(e.activate)!.closest("form")!;
    await set(form.querySelector('[name="rangeNo"]')!, "AB");
    await act(async () => form.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true })));
    expect(s.fns.eInvoiceActivateChannelAccount).toHaveBeenCalledWith({ entityNo: "E1", accountNo: "A1", rangeNo: "AB", expectedRouteVersion: 0 });
  });
});

it("B7 一次回全量的列表按页切", () => {
  const rows = Array.from({ length: 45 }, (_, i) => i);
  expect(slicePage(rows, { page: 3, size: 20 })).toEqual({ records: [40, 41, 42, 43, 44], total: 45 });
});

describe("B8 没有审批单的流程", () => {
  const a = APPROVALS_COPY.zh;
  const inst = { instanceNo: "PI1", subject: { type: "t", ref: "S1" }, status: { code: "failed_open", name: "开店失败" }, statusCategory: "WAITING", open: true };
  it("失败的能重试，放弃要写原因", async () => {
    s.query = "instance=PI1";
    s.opskit = { instance: vi.fn(async () => inst), history: vi.fn(async () => []), transition: vi.fn(async () => ({})) };
    await render(h(ApprovalDetailPage));
    await click(a.retry, host);
    await click("confirm.ok", top());
    expect(s.opskit.transition).toHaveBeenLastCalledWith("PI1", "retry_open", undefined);
    await click(a.abandon, host);
    expect(btn("confirm.ok", top())!.disabled).toBe(true);
    await set(top().querySelector("input,textarea")!, "不开了");
    await click("confirm.ok", top());
    expect(s.opskit.transition).toHaveBeenLastCalledWith("PI1", "abandon_open", "不开了");
  });
  it("没失败的只读", async () => {
    s.query = "instance=PI1";
    s.opskit = { instance: vi.fn(async () => ({ ...inst, status: { code: "exec_open" } })), history: vi.fn(async () => []) };
    await render(h(ApprovalDetailPage));
    expect(host.textContent).toContain("PI1");
    expect(btn(a.retry)).toBeUndefined();
  });
});

it("B9 渠道账户逐页取完，每页不超过 100", async () => {
  const list = vi.fn(async ({ page }: { page: number }) => ({ records: Array.from({ length: page === 3 ? 5 : 100 }, () => ({})), total: 205 }));
  const rows = await allAccounts({ channelAccounts: { list } } as never);
  expect(rows).toHaveLength(205);
  expect(list.mock.calls.map(([q]) => q)).toEqual([1, 2, 3].map((page) => ({ page, size: 100 })));
});

it("B11 所属小区自己搜，换搜索词不丢已选", async () => {
  const c = COMMUNITIES_COPY.zh, onSave = vi.fn();
  s.fns.listCommunities = vi.fn(async (q: { keyword?: string }) => q.keyword
    ? paged({ communityNo: "C9", name: "远处苑" })
    : paged({ communityNo: "C1", name: "阳光里" }, { communityNo: "B1", name: "3 栋", parentNo: "C1" }));
  await render(h(BuildingDialog, { c, saving: false, onSave, onClose: vi.fn() }));
  await set(top().querySelector("#b-name")!, "5 栋");
  await pick("b-parent", "C1");
  await act(async () => document.querySelector<HTMLElement>("#b-parent")!.click());
  await settle();
  // 楼栋不列：归属只做两层
  expect([...document.querySelectorAll<HTMLElement>('[role="option"]')].map((o) => o.dataset.value)).toEqual(["C1"]);
  await set(document.querySelector('input[role="combobox"]')!, "远处");
  await settle(350); await settle();
  expect(document.querySelector("#b-parent")!.textContent).toContain("阳光里");
  await act(async () => document.querySelector<HTMLElement>('[role="option"][data-value="C9"]')!.click());
  await settle();
  await click(c.save, top());
  expect(onSave).toHaveBeenCalledWith({ name: "5 栋", address: undefined, parentNo: "C9", parentName: "远处苑" });
});

it("B12 退回根级后不再显示商家填的区划，也不能通过", async () => {
  const c = COMMUNITIES_COPY.zh;
  const apply = { applyNo: "CA1", name: "新小区", merchantName: "店", status: "PENDING", located: true, regionCode: "440304001" } as unknown as CommunityApply;
  await render(h(ApplyApproveDialog, { c, apply, onClose: vi.fn(), onDone: vi.fn() }));
  expect(btn(c.applyApproveConfirm)!.disabled).toBe(false);
  await click("region:440304001", top());
  expect(btn("region:", top())).toBeDefined();
  expect(btn(c.applyApproveConfirm)!.disabled).toBe(true);
});

it("B14 毁约达上限：授予项灰掉并写明次数", async () => {
  const c = MERCHANTS_COPY.zh;
  s.data.listMerchants = paged({ merchantNo: "M1", name: "店", status: "ACTIVE", verified: false, breachCount: 3, communityNos: [], categoryCodes: [] });
  await render(h(MerchantListTab, { c }));
  const item = (await openMenu()).find((x) => x.textContent === "毁约 3 次，不能授予认证标")!;
  expect(item.getAttribute("aria-disabled")).toBe("true");
});
