// @vitest-environment happy-dom
// 运营看发放记录（会员营销 功能-23）：平台发的与商家批量发的同表；筛选按完整编号；三语。
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import type { OpsCouponIssue } from "@/lib/types";
const get = vi.hoisted(() => vi.fn());
vi.mock("@/lib/api/http-client", () => ({ client: { get } }));
vi.mock("@/lib/api", async () => ({ api: (await import("@/lib/api/https/member")).memberHttp, IS_MOCK: false }));
import { IssuesTab, issueAudience } from "@/app/marketing/issues-tab";
import { MARKETING_COPY } from "@/app/marketing/copy";
import { memberMock } from "@/lib/api/mocks/member";
import { traditionalCopy } from "@/lib/i18n/zh-tw";

const zh = MARKETING_COPY.zh;
const bulk: OpsCouponIssue = {
  issueNo: "PB1", documentNo: "D-1", couponNo: "CP1", title: "满减券", entityNo: "M1", entityName: "张记", issueMode: "TARGETED",
  targetDesc: null, segmentNo: null, audiences: [{ type: "LEVEL", value: "SLEEPING" }, { type: "TAG", value: "T9" }], planned: 60, issued: 37,
  skipped: 23, skipReasons: [{ reason: "UNREACHABLE", count: 15 }, { reason: "NEW_REASON", count: 8 }],
  maxExposureAmount: 18500, currency: "TWD", operatorNo: "B-1", issuedAt: 1_760_000_000_000,
};
const single: OpsCouponIssue = {
  ...bulk, issueNo: "PB2", documentNo: null, entityNo: "PLATFORM", entityName: null, issueMode: "SINGLE_USER", targetDesc: "客诉补偿",
  audiences: [], planned: 1, issued: 1, skipped: 0, skipReasons: [], operatorNo: "OPS-1",
};
let host: HTMLDivElement, root: Root, query: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  get.mockReset().mockResolvedValue({ records: [single, bulk], total: 2, page: 1, size: 20 });
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  query = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); query.clear(); host.remove(); });
const show = async (rows = 2) => {
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(IssuesTab, { c: zh }))));
  await vi.waitFor(async () => { await act(async () => {}); expect(host.querySelectorAll("tbody tr").length).toBe(rows); expect(host.textContent).toContain(rows > 1 ? "满减券" : zh.emptyIssues); });
};

it("平台发给个人的与商家批量发的都列出来，跳过原因逐项说清，不认识的原因原样显示", async () => {
  await show();
  const [a, b] = [...host.querySelectorAll("tbody tr")].map((r) => r.textContent!);
  expect(a).toContain("平台发给个人"); expect(a).toContain("客诉补偿"); expect(a).not.toContain("PLATFORM");
  expect(b).toContain("商家批量发放"); expect(b).toContain("张记"); expect(b).toContain("沉睡会员、标签 T9"); expect(b).toContain("37 / 60");
  expect(b).toContain("联系不到 15"); expect(b).toContain("NEW_REASON 8"); expect(b).toContain("185");
});

it("请求走运营端发券记录接口；空筛选不带参数，填了按完整编号传", async () => {
  await show();
  expect(get).toHaveBeenLastCalledWith("/ops/promotion/coupon-issue/list", expect.objectContaining({ entityNo: undefined, couponNo: undefined, page: 1 }));
  const input = host.querySelector<HTMLInputElement>(`input[placeholder="${zh.issueFilterMerchantPh}"]`)!;
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input, " M1 ");
    input.dispatchEvent(new Event("input", { bubbles: true }));
  });
  await vi.waitFor(() => expect(get).toHaveBeenLastCalledWith("/ops/promotion/coupon-issue/list", expect.objectContaining({ entityNo: "M1", page: 1 })));
});

it("没有记录时给说明，不是空白", async () => {
  get.mockResolvedValue({ records: [], total: 0, page: 1, size: 20 });
  await show(1);
});

it("三种语言都能说清发给谁", () => {
  expect(issueAudience(traditionalCopy(zh, MARKETING_COPY["zh-TW"]) as typeof zh, bulk)).toBe("沉睡會員、標籤 T9");
  expect(issueAudience(MARKETING_COPY.en, bulk)).toBe("Dormant, Tag T9");
  expect(issueAudience(zh, { ...bulk, audiences: [], segmentNo: "SG1" })).toBe("人群 SG1");
  expect(issueAudience(zh, { ...bulk, audiences: [{ type: "ALL", value: null }] })).toBe("全部会员");
});

it("演示数据：两种发放同表、新的在前，按商家筛得到", async () => {
  const all = await memberMock.listOpsCouponIssues({ size: 50 });
  expect(new Set(all.records.map((r) => r.issueMode))).toEqual(new Set(["SINGLE_USER", "TARGETED"]));
  expect(all.records.map((r) => r.issuedAt)).toEqual(all.records.map((r) => r.issuedAt).toSorted((x, y) => y - x));
  expect((await memberMock.listOpsCouponIssues({ entityNo: "M0001" })).records.map((r) => r.entityNo)).toEqual(["M0001"]);
});
