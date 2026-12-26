// @vitest-environment happy-dom
// 订单检索里的门店单（D65）：后端给的商家名、交付方式、父单号都是 null
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { Order } from "@/lib/types";

const mock = vi.hoisted(() => ({ list: vi.fn(), siblings: vi.fn() }));
vi.mock("@/lib/api", () => ({ api: { listOrders: mock.list, listSiblingOrders: mock.siblings } }));
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: vi.fn() }), usePathname: () => "/orders", useSearchParams: () => new URLSearchParams(),
}));

import { SearchTab } from "@/app/orders/search-tab";
import { ORDERS_COPY } from "@/app/orders/copy";

const c = ORDERS_COPY.zh;
const online: Order = {
  orderNo: "OS-ONLINE", parentNo: "PG1", status: "COMPLETED", merchantNo: "M1", merchantName: "邻家便利",
  communityNo: "C1", communityName: "阳光里", fulfillType: "STORE_PICKUP", trafficSource: "PLATFORM",
  buyerNickname: "小林", items: [], payAmount: 10000, currency: "TWD", createdAt: "2026-12-25T00:00:00Z",
};
const counter = {
  ...online, orderNo: "OS-COUNTER", parentNo: null, merchantNo: "M2", merchantName: null, communityNo: null,
  communityName: undefined, fulfillType: null, trafficSource: "MERCHANT_OWNED", buyerNickname: null,
} as unknown as Order;

let root: Root;
let host: HTMLDivElement;
async function flush() { await act(async () => { await new Promise((r) => setTimeout(r, 20)); }); }
async function open(row: Order) {
  mock.list.mockResolvedValue({ records: [row], total: 1, page: 1, size: 20 });
  mock.siblings.mockResolvedValue([row]);
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  await act(async () => { root.render(h(QueryClientProvider, { client }, h(SearchTab, { c }))); });
  await flush();
}
const cells = () => Array.from(host.querySelectorAll("tbody td")).map((td) => td.textContent);
async function detail() {
  const button = Array.from(host.querySelectorAll("button")).find((b) => b.textContent === c.actionDetail)!;
  await act(async () => { button.click(); });
  await flush();
  return document.querySelector('[role="dialog"]')!.textContent!;
}

beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.clearAllMocks();
});
afterEach(async () => { await act(async () => root.unmount()); document.body.innerHTML = ""; });

describe("订单检索", () => {
  it("门店单：商家退到编号，没有的字段写「—」，列表与详情都不出现 null", async () => {
    await open(counter);
    expect(cells().slice(1, 6)).toEqual(["M2", "—", "—", "商家自带", "—"]);
    const text = await detail();
    expect(text).toContain("M2");
    expect(text).not.toMatch(/null|undefined|\{no\}/);
  });

  it("门店单没有父单号，不去查兄弟单", async () => {
    await open(counter);
    expect(await detail()).toContain(c.noSiblings);
    expect(mock.siblings).not.toHaveBeenCalled();
  });

  it("线上单照旧：商家名、交付方式、父单号、兄弟单", async () => {
    await open(online);
    expect(cells().slice(1, 6)).toEqual(["邻家便利", "阳光里", "门店自提", "平台流量", "小林"]);
    expect(await detail()).toContain("父单 PG1");
    expect(mock.siblings).toHaveBeenCalledWith("PG1");
  });
});
