import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, it } from "vitest";
import { tNav } from "./i18n/nav-labels";
import { NAV, visibleLeaves } from "./nav";
import { BACKEND_ROLE_PERMS } from "./permissions";

// 门店订单三页（TDD-运营端门店订单与异常收款页面）：只读、挂 pay:order:view、菜单三语齐全。
const HREFS = ["/store-orders", "/store-orders?tab=terminal", "/store-orders?tab=abnormal"];
const finance = NAV.find((s) => s.key === "finance")!;
const leaves = finance.children!.filter((l) => HREFS.includes(l.href));

it("三个叶子都在，且只有持有 pay:order:view 的角色看得见", () => {
  expect(leaves.map((l) => l.href)).toEqual(HREFS);
  for (const [role, perms] of Object.entries(BACKEND_ROLE_PERMS)) {
    const seen = visibleLeaves(finance, perms).map((l) => l.href).filter((h) => HREFS.includes(h));
    expect(seen, role).toEqual(perms.includes("*") || perms.includes("pay:order:view") ? HREFS : []);
  }
});

it("菜单名简体、繁体、英文都有，互不相同", () => {
  for (const l of leaves) {
    const [tw, en] = [tNav(l.label, "zh-TW"), tNav(l.label, "en")];
    expect(tw, l.label).not.toBe(l.label);
    expect(en, l.label).toMatch(/^[A-Za-z ]+$/);
  }
});

it("页面与接口层只读：不调「原路退回」等任何写接口", () => {
  const dir = join(__dirname, "../app/store-orders");
  const sources = readdirSync(dir).map((f) => readFileSync(join(dir, f), "utf8"));
  sources.push(readFileSync(join(__dirname, "api/https/store-order.ts"), "utf8"));
  for (const src of sources) {
    expect(src).not.toContain("abnormal-payments/return");
    expect(src).not.toMatch(/useMutation|client\.(put|patch|delete)\(/);
  }
  // 唯一的 POST 是按单号取详情（接口规范：带业务参数的查询走请求体）
  const posts = sources.flatMap((s) => [...s.matchAll(/client\.post\("([^"]+)"/g)].map((m) => m[1]));
  expect(posts).toEqual(["/ops/store-order/detail"]);
});
