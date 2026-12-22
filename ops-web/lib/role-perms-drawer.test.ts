// @vitest-environment happy-dom
// 保存角色权限是整份覆盖：没读到库里已勾的之前不许保存，否则会把这个角色的权限清空。
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
const s = vi.hoisted(() => ({ get: vi.fn(), set: vi.fn() }));
vi.mock("@/lib/api", () => ({ api: { getRolePoints: s.get, setRolePoints: s.set } }));
vi.mock("@/app/payment-center/module", () => ({ RolePayScope: () => null }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn() } }));
import { RolePermsDrawer } from "@/app/iam/role-perms-drawer";
import { IAM_COPY } from "@/app/iam/copy";
const c = IAM_COPY.zh;
const functions = [{ functionCode: "F", name: "功能", points: [
  { pointCode: "P1", name: "查看", pointType: "MENU", backendStatus: "READY" }, { pointCode: "P2", name: "编辑", pointType: "ACTION", backendStatus: "READY" },
] }] as never;
let host: HTMLDivElement, root: Root, query: QueryClient;
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 30)); });
const save = () => [...document.querySelectorAll("button")].find((b) => b.textContent === c.save)!;
async function mount() {
  await act(async () => root.render(h(QueryClientProvider, { client: query }, h(RolePermsDrawer, { c, roleCode: "R1", name: "客服", builtin: false, functions, showPayScope: false, onClose: vi.fn() })))); await settle();
}
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.resetAllMocks(); s.set.mockResolvedValue({});
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  query = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 60_000 }, mutations: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); query.clear(); host.remove(); });

it("cannot save while the granted points are still loading", async () => {
  let done!: (v: string[]) => void; s.get.mockImplementation(() => new Promise((r) => { done = r; }));
  await mount(); expect(save().disabled).toBe(true);
  await act(async () => done(["P1"])); await settle();
  expect(save().disabled).toBe(false); await act(async () => save().click()); await settle();
  expect(s.set).toHaveBeenCalledWith("R1", ["P1"]);
});
it("shows the failure and cannot save until a retry succeeds", async () => {
  s.get.mockRejectedValueOnce(new Error("接口挂了")).mockResolvedValue(["P1", "P2"]);
  await mount(); expect(save().disabled).toBe(true); expect(document.body.textContent).toContain("接口挂了"); expect(document.querySelector('[role="checkbox"]')).toBeNull();
  await act(async () => [...document.querySelectorAll<HTMLButtonElement>("[data-audit-error] button")][0]!.click()); await settle();
  expect(save().disabled).toBe(false); expect(s.set).not.toHaveBeenCalled();
});
it("rereads instead of trusting a cached copy that may be out of date", async () => {
  query.setQueryData(["role-points", "R1"], []); s.get.mockResolvedValue(["P1"]);
  await mount(); expect(s.get).toHaveBeenCalledTimes(1);
  await act(async () => save().click()); await settle(); expect(s.set).toHaveBeenCalledWith("R1", ["P1"]);
});
