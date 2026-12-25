// @vitest-environment happy-dom
// 收起没有后端的菜单（会员营销 功能-23）：清单与契约欠账对账、菜单与直达网址都不出现、页内有后端的部分仍可用。
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { act, createElement as h, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { BACKEND_PENDING, isBackendPending } from "./backend-pending";
import { NAV, navSearchEntries, routeBackendPending, visibleLeaves, visibleSections, visibleTabKeys } from "./nav";
import { BACKEND_ROLE_PERMS } from "./permissions";
import { platformCatalog } from "./platform-nav";

const url = vi.hoisted(() => ({ path: "/", query: "" }));
const refunds = vi.hoisted(() => vi.fn());
const types = vi.hoisted(() => vi.fn());
vi.mock("next/navigation", () => ({ usePathname: () => url.path, useSearchParams: () => new URLSearchParams(url.query) }));
vi.mock("next/link", () => ({ default: ({ children }: { children: ReactNode }) => h("a", {}, children) }));
vi.mock("@/lib/api", () => ({ api: { manualOrderPointsRefunds: refunds, pointsTypes: types }, IS_MOCK: true }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/components/ui/tab-header", () => ({ TabHeader: ({ tabs }: { tabs: { label: string }[] }) => h("h1", {}, tabs[0].label) }));
import { PhaseGuard } from "@/components/layout/phase-guard";
import PointsTransactionsPage from "@/app/points/transactions/page";
import { useLocaleStore } from "./stores/locale";
import { useServerMenu } from "./stores/server-menu";

const HIDDEN = Object.keys(BACKEND_PENDING).filter((k) => !k.includes("#"));
const allHrefs = NAV.flatMap((s) => (s.children ?? []).map((l) => l.href));

describe("清单", () => {
  it("每一条的接口都还在「后端没有」的欠账里 —— 红了说明后端补上了，删掉那一行恢复菜单", () => {
    const debts = new Set(readFileSync(join(import.meta.dirname, "../known-mock-endpoints.txt"), "utf8").split("\n").map((l) => l.trim()));
    const landed = Object.entries(BACKEND_PENDING).flatMap(([k, eps]) => eps.filter((e) => !debts.has(e)).map((e) => `${k} ← ${e}`));
    expect(landed).toEqual([]);
  });
  it("只收真实存在的菜单叶子（写错 href 等于没收）", () => {
    for (const key of Object.keys(BACKEND_PENDING)) expect(allHrefs).toContain(key.split("#")[0]);
  });
});

describe("菜单", () => {
  it("菜单、完整功能目录、搜索里都没有；服务端菜单仍下发也一样", () => {
    const server = new Set(platformCatalog().flatMap((s) => (s.children ?? []).map((l) => l.href)));
    for (const hrefs of [undefined, server]) {
      const shown = visibleSections(["*"], hrefs, platformCatalog()).flatMap((s) => visibleLeaves(s, ["*"], hrefs)).map((l) => l.href);
      const found = navSearchEntries(["*"], hrefs, platformCatalog()).map((e) => e.href);
      expect([...shown, ...found].filter(isBackendPending)).toEqual([]);
      expect(shown).toContain("/points/transactions");
      expect(shown).toContain("/marketing?tab=issues");
    }
    expect(visibleTabKeys("/marketing", ["coupons", "issues", "member"], ["*"])).toEqual(["coupons", "issues"]);
  });
  it("收起后没有剩下可用菜单的分区一起不出现，不留空入口", () => {
    const only = new Set(["/points/types", "/orders"]);
    const keys = visibleSections([], only).map((s) => s.key);
    expect(keys).toContain("order");
    expect(keys).not.toContain("marketing");
    for (const [role, perms] of Object.entries(BACKEND_ROLE_PERMS)) {
      const marketing = visibleSections(perms).find((s) => s.key === "marketing");
      if (marketing) expect(visibleLeaves(marketing, perms).length, role).toBeGreaterThan(0);
    }
  });
  it("直达网址按菜单同一份清单判", () => {
    for (const href of HIDDEN) {
      const [path, qs] = href.split("?");
      expect(routeBackendPending(`${path}/`, new URLSearchParams(qs).get("tab")), href).toBe(true);
    }
    expect(routeBackendPending("/marketing", null)).toBe(false);
    expect(routeBackendPending("/marketing", "issues")).toBe(false);
    expect(routeBackendPending("/points/transactions", null)).toBe(false);
  });
});

describe("界面", () => {
  let host: HTMLDivElement, root: Root, query: QueryClient;
  const render = (node: ReactNode) => act(async () => root.render(h(QueryClientProvider, { client: query }, node)));
  beforeEach(() => {
    (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.clearAllMocks();
    host = document.createElement("div"); document.body.append(host); root = createRoot(host);
    query = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  });
  afterEach(async () => { await act(async () => { root.unmount(); useLocaleStore.setState({ locale: "zh" }); }); query.clear(); host.remove(); });

  it("直接输网址看到说明，页面本身不挂载（不会去调不存在的接口），三种语言都有", async () => {
    const page = vi.fn(() => h("p", {}, "PAGE"));
    url.path = "/marketing/"; url.query = "tab=member";
    for (const [locale, text] of [["zh", "这个页面的服务还没有上线"], ["zh-TW", "這個頁面的服務還沒有上線"], ["en", "not live yet"]] as const) {
      await act(async () => useLocaleStore.setState({ locale }));
      await render(h(PhaseGuard, null, h(page)));
      expect(host.textContent).toContain(text);
    }
    expect(page).not.toHaveBeenCalled();
    url.query = "tab=issues";
    await render(h(PhaseGuard, null, h(page)));
    expect(host.textContent).toBe("PAGE");
  });

  it("服务端菜单里也没有这一页时仍说「尚未开放」，不说成没权限（否则会去找管理员授权）", async () => {
    const before = useServerMenu.getState();
    await act(async () => useServerMenu.setState({ loaded: true, hrefSet: new Set(["/marketing?tab=issues"]) }));
    url.path = "/marketing/"; url.query = "tab=member";
    await render(h(PhaseGuard, null, h("p", {}, "PAGE")));
    expect(host.textContent).toContain("这个页面的服务还没有上线");
    await act(async () => useServerMenu.setState(before, true));
  });

  it("「发放核销」只留退款人工处理，不去调没有后端的流水接口", async () => {
    await render(h(PointsTransactionsPage));
    expect(host.querySelector("h1")!.textContent).toBe("退款人工处理");
    expect(host.querySelector('input[placeholder="输入完整门店编号"]')).not.toBeNull();
    expect(types).not.toHaveBeenCalled();
  });
});
