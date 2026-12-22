// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";

const http = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), success: vi.fn() }));
const nav = vi.hoisted(() => ({ tab: "staffs" }));
vi.mock("@/lib/notify", () => ({ notify: { success: http.success } }));
vi.mock("@/lib/api/http-client", () => ({ client: http }));
vi.mock("@/lib/api", async () => {
  const { iamHttp } = await import("@/lib/api/https/iam");
  return { api: iamHttp };
});
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));
vi.mock("@/lib/auth", () => ({ useAuth: (select: (state: { username: string }) => unknown) => select({ username: "admin@neargo.ai" }) }));
vi.mock("@/lib/use-page-tab", () => ({ usePageTab: () => [nav.tab, vi.fn()], useNavTabs: () => [] }));
vi.mock("@/lib/use-paging", () => ({ usePaging: () => ({ page: 1, size: 10, setPage: vi.fn(), setSize: vi.fn() }) }));
vi.mock("@/lib/i18n", () => ({ useT: () => (key: string) => key, useI18n: () => ({ locale: "zh", t: (key: string) => ({
  "role.CS": "客服", "role.ANALYST": "数据分析", "role.MERCHANT_BD": "商家运营",
}[key] ?? key) }) }));
vi.mock("@/components/ui/tab-header", () => ({ TabHeader: () => null }));
vi.mock("@/components/ui/drawer", () => ({
  Drawer: ({ open, children, footer }: { open: boolean; children: unknown; footer: unknown }) => open ? h("aside", {}, children as never, footer as never) : null,
  Field: ({ children }: { children: unknown }) => h("div", {}, children as never),
}));

import IamPage from "@/app/iam/page";
let host: HTMLDivElement, root: Root, query: QueryClient;
const staff = (staffNo: string, name: string, roles: string[]) => ({ staffNo, username: `${staffNo}@neargo.ai`, realName: name, roles, status: "ACTIVE" });
const role = (roleCode: string, name: string, builtin = false) => ({ roleCode, name, builtin, endCode: "OPS", pointCount: 3, staffCount: 1 });
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  nav.tab = "staffs";
  http.get.mockReset(); http.post.mockReset(); http.success.mockReset();
  http.get.mockImplementation(async (path: string) => path === "/ops/staffs" ? {
    records: [staff("review", "审核员", ["STORE_APPLY_REVIEW", "SUPPORT"]), staff("legacy", "旧配置员", ["NP_IT_CONFIG"])], total: 2, page: 1, size: 10,
  } : path === "/ops/perm/roles" ? [role("STORE_APPLY_REVIEW", "入驻审核"), role("SUPPORT", "客服", true)] : []);
  http.post.mockImplementation(async (_path: string, body: { roles: string[] }) => staff("review", "审核员", body.roles));
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  query = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); query.clear(); host.remove(); });

it("shows custom role names and unknown raw codes while keeping canonical labels and raw multi-role edits", async () => {
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(IamPage))));
  await act(async () => { await new Promise((resolve) => setTimeout(resolve, 30)); });
  const rows = [...host.querySelectorAll("tbody tr")];
  expect(rows[0]?.textContent).toContain("入驻审核");
  expect(rows[0]?.textContent).toContain("客服");
  expect(rows[1]?.textContent).toContain("NP_IT_CONFIG");
  expect(host.querySelector("tbody")?.textContent).not.toContain("数据分析");
  await act(async () => [...rows[0]!.querySelectorAll("button")].find((button) => button.textContent === "编辑")!.click());
  // SUPPORT must be selected on opening. Removing it should preserve the custom role unchanged.
  await act(async () => [...host.querySelectorAll("aside button")].find((button) => button.textContent === "客服")!.click());
  await act(async () => [...host.querySelectorAll("aside button")].find((button) => button.textContent === "保存")!.click());
  expect(http.post).toHaveBeenCalledWith("/ops/staff/roles", { staffNo: "review", roles: ["STORE_APPLY_REVIEW"] });
});

async function createStaffFromPage(initialPassword: string | null, deliveredTo: string | null) {
  http.post.mockResolvedValue({ staff: staff("created", "新审核员", ["STORE_APPLY_REVIEW"]), initialPassword, deliveredTo });
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(IamPage))));
  await act(async () => { await new Promise((resolve) => setTimeout(resolve, 30)); });
  await act(async () => [...host.querySelectorAll("button")].find((button) => button.textContent?.trim() === "新建员工")!.click());
  await act(async () => {
    for (const [id, value] of [["ns-username", "created@neargo.ai"], ["ns-name", "新审核员"]]) {
      const input = host.querySelector(`#${id}`) as HTMLInputElement;
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input, value);
      input.dispatchEvent(new Event("input", { bubbles: true }));
    }
  });
  await act(async () => [...host.querySelectorAll("aside button")].find((button) => button.textContent === "入驻审核")!.click());
  await act(async () => [...host.querySelectorAll("aside button")].find((button) => button.textContent === "保存")!.click());
  expect(http.post).toHaveBeenCalledWith("/ops/staffs", { username: "created@neargo.ai", realName: "新审核员", roles: ["STORE_APPLY_REVIEW"] });
}

it("shows the one-time password only when response mode actually returns one", async () => {
  await createStaffFromPage("once-only-fixture", null);
  expect(host.querySelector("aside code")?.textContent).toBe("once-only-fixture");
  expect(http.success).not.toHaveBeenCalled();
});

it("mail mode shows the masked destination without opening an empty password drawer", async () => {
  await createStaffFromPage(null, "c***@neargo.ai");
  expect(host.querySelector("aside")).toBeNull();
  expect(http.success).toHaveBeenCalledWith("员工已创建；初始密码邮件已提交发送至 c***@neargo.ai，请本人查收。");
});

it("keeps the one-time password on screen across a tab switch and drops it for good once closed", async () => {
  await createStaffFromPage("once-only-fixture", null);
  nav.tab = "menu";
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(IamPage))));
  expect(host.querySelector("aside code")?.textContent).toBe("once-only-fixture");
  await act(async () => [...host.querySelectorAll("aside button")].find((button) => button.textContent === "我已记下")!.click());
  nav.tab = "staffs";
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(IamPage))));
  expect(document.body.textContent).not.toContain("once-only-fixture");
});

async function mountTab(tab: string) {
  nav.tab = tab;
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(IamPage))));
  await act(async () => { await new Promise((resolve) => setTimeout(resolve, 30)); });
}
/** 打开某一行的「更多」菜单并点其中一项 */
async function pickFromMore(rowText: string, item: string) {
  const row = [...host.querySelectorAll("tbody tr")].find((r) => r.textContent!.includes(rowText))!;
  const trigger = row.querySelector('button[aria-haspopup="menu"]')!;
  await act(async () => trigger.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })));
  await act(async () => ([...document.querySelectorAll('[role="menuitem"]')].find((x) => x.textContent === item) as HTMLElement).click());
}
const dialogButton = (text: string) =>
  [...document.querySelectorAll('[role="dialog"] button')].find((b) => b.textContent === text) as HTMLButtonElement;
async function type(input: HTMLInputElement, value: string) {
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input, value);
    input.dispatchEvent(new Event("input", { bubbles: true }));
  });
}

it("disables an account only after its own confirmation", async () => {
  await mountTab("staffs");
  await pickFromMore("审核员", "停用");
  expect(http.post).not.toHaveBeenCalled();
  await act(async () => dialogButton("确认停用").click());
  expect(http.post).toHaveBeenCalledWith("/ops/staff/enabled", { staffNo: "review", enabled: false });
});

it("requires typing the username before a super admin can be disabled", async () => {
  http.get.mockImplementation(async (path: string) => path === "/ops/staffs"
    ? { records: [staff("root", "超管", ["SUPER_ADMIN"])], total: 1, page: 1, size: 10 } : []);
  await mountTab("staffs");
  await pickFromMore("超管", "停用");
  expect(dialogButton("确认停用").disabled).toBe(true);
  await type(document.querySelector('[role="dialog"] input') as HTMLInputElement, "root@neargo.ai");
  await act(async () => dialogButton("确认停用").click());
  expect(http.post).toHaveBeenCalledWith("/ops/staff/enabled", { staffNo: "root", enabled: false });
});

it("changes the second-factor exemption only with a written reason", async () => {
  await mountTab("staffs");
  await pickFromMore("审核员", "免二次验证");
  expect(dialogButton("confirm.ok").disabled).toBe(true);
  await type(document.querySelector('[role="dialog"] input') as HTMLInputElement, "自动化账号");
  await act(async () => dialogButton("confirm.ok").click());
  expect(http.post).toHaveBeenCalledWith("/ops/staff/second-factor-exempt", { staffNo: "review", exempt: true, reason: "自动化账号" });
});

it("deletes a custom role only after confirmation and never offers it for a built-in role", async () => {
  await mountTab("roles");
  await pickFromMore("入驻审核", "删除");
  expect(http.post).not.toHaveBeenCalled();
  await act(async () => dialogButton("确认删除").click());
  expect(http.post).toHaveBeenCalledWith("/ops/perm/role/delete", { roleCode: "STORE_APPLY_REVIEW" });
  const builtin = [...host.querySelectorAll("tbody tr")].find((r) => r.textContent!.includes("SUPPORT"))!;
  await act(async () => builtin.querySelector('button[aria-haspopup="menu"]')!
    .dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true })));
  expect([...document.querySelectorAll('[role="menuitem"]')].map((x) => x.textContent)).toEqual(["强制重新登录"]);
});

it("closes a role template only with a reason, keeping its audience and entity list", async () => {
  const put = vi.fn(async () => undefined);
  Object.assign(http, { put });
  http.get.mockImplementation(async (path: string) => path === "/ops/biz-role-templates" ? [{
    meta: { category: "BUSINESS", description: "", industry: "", tier: "", sortNo: 1 }, templateCode: "CASHIER", rev: 2, name: "收银",
    points: ["a"], draft: false, availability: "OPEN", audience: "ALLOWLIST", entities: ["E1"], lockVersion: 5, adoptedCount: 3, publishedPoints: ["a"],
  }] : []);
  await mountTab("templates");
  await pickFromMore("收银", "关闭");
  expect(dialogButton("confirm.ok").disabled).toBe(true);
  await type(document.querySelector('[role="dialog"] input') as HTMLInputElement, "不再使用");
  expect(put).not.toHaveBeenCalled();
  await act(async () => dialogButton("confirm.ok").click());
  expect(put).toHaveBeenCalledWith("/ops/biz-role-template/availability",
    { templateCode: "CASHIER", expectedVersion: 5, reason: "不再使用", availability: "CLOSED", audience: "ALLOWLIST", entities: ["E1"] });
});
