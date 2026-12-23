// @vitest-environment happy-dom
// 门店的餐饮点餐能力：读到的值、二次确认、版本冲突、没有营业设定、只读。
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api/error";

const s = vi.hoisted(() => ({ get: vi.fn(), save: vi.fn(), post: vi.fn(), canEdit: true }));
vi.mock("@/lib/api", () => ({ api: { getFoodStoreCapability: s.get, saveFoodStoreCapability: s.save } }));
vi.mock("@/lib/api/http-client", () => ({ client: { post: s.post, get: vi.fn() } }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => s.canEdit }));

import { FoodCapabilityDrawer } from "@/app/merchants/food-capability-drawer";
import { FOOD_CAPABILITY_COPY } from "@/app/merchants/food-capability-copy";
import { storeHttp } from "@/lib/api/https/store";
import { storeMock } from "@/lib/api/mocks/store";
import type { StoreGovern } from "@/lib/types";
import { useLocaleStore } from "@/lib/stores/locale";

const c = FOOD_CAPABILITY_COPY.zh;
const store = { storeNo: "S1", merchantNo: "E1", name: "面馆", merchantName: "面馆公司" } as StoreGovern;
const current = { entityNo: "E1", storeNo: "S1", payPolicy: "PREPAY", prepayDineIn: false, prepayDiningMinutes: 90, postpayDeferRetailOrder: false, version: 3 };
const body = { entityNo: "E1", storeNo: "S1", prepayDineIn: true, prepayDiningMinutes: 90, postpayDeferRetailOrder: false, version: 3 };

let root: Root, host: HTMLDivElement, client: QueryClient;
const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
const text = () => document.body.textContent ?? "";
const button = (label: string) => [...document.querySelectorAll("button")].find((b) => b.textContent === label);
const click = async (el: HTMLElement | null | undefined) => { await act(async () => el!.click()); await settle(); };
const toggle = () => click(document.querySelector<HTMLElement>('[role="checkbox"]'));
const minutesInput = () => document.getElementById("food-dining-minutes") as HTMLInputElement;
async function setMinutes(value: string) {
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(minutesInput(), value);
    minutesInput().dispatchEvent(new Event("input", { bubbles: true }));
  });
}
async function mount() {
  await act(async () => root.render(h(QueryClientProvider, { client }, h(FoodCapabilityDrawer, { store, onClose: vi.fn() }))));
  await settle();
}

beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  vi.clearAllMocks();
  useLocaleStore.setState({ locale: "zh" });
  s.canEdit = true;
  s.get.mockResolvedValue(current);
  s.save.mockImplementation(async (v) => ({ ...current, ...v, version: 4 }));
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
  client = new QueryClient();
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

describe("餐饮点餐能力抽屉", () => {
  it("打开先付堂食要先确认，确认后带 version 与幂等键保存", async () => {
    await mount();
    expect(s.get).toHaveBeenCalledWith("E1", "S1");
    expect(text()).toContain(c.prepay);
    expect(text()).toContain(c.deferOff);
    await toggle();
    await click(button(c.save));
    expect(s.save).not.toHaveBeenCalled();
    expect(text()).toContain(c.confirmDesc);
    await click(button(c.confirmOk));
    expect(s.save).toHaveBeenCalledWith(body, expect.stringMatching(/^[\w-]{36}$/));
    // 保存后按新版本继续改；关掉不用确认
    await toggle();
    await click(button(c.save));
    expect(s.save).toHaveBeenLastCalledWith({ ...body, prepayDineIn: false, version: 4 }, expect.any(String));
  });

  it("用餐时长只收 1 到 1440 的整数，只改时长不用确认", async () => {
    await mount();
    for (const bad of ["", "0", "1441", "1.5"]) {
      await setMinutes(bad);
      expect(button(c.save)!.disabled, bad).toBe(true);
    }
    expect(text()).toContain(c.minutesInvalid);
    await setMinutes("1440");
    await click(button(c.save));
    expect(s.save).toHaveBeenCalledWith({ ...body, prepayDineIn: false, prepayDiningMinutes: 1440 }, expect.any(String));
  });

  it("版本冲突：收起确认框、不让再存，刷新后从最新的值重来", async () => {
    s.save.mockRejectedValueOnce(new ApiError(10409, "conflict"));
    await mount();
    await toggle();
    await click(button(c.save));
    await click(button(c.confirmOk));
    expect(button(c.confirmOk)).toBeUndefined();
    expect(text()).toContain(c.conflict);
    expect(button(c.save)!.disabled).toBe(true);
    s.get.mockResolvedValue({ ...current, prepayDiningMinutes: 120, version: 8 });
    await click(button(c.refresh));
    expect(text()).not.toContain(c.conflict);
    expect(minutesInput().value).toBe("120");
    await setMinutes("60");
    await click(button(c.save));
    expect(s.save).toHaveBeenLastCalledWith({ ...body, prepayDineIn: false, prepayDiningMinutes: 60, version: 8 }, expect.any(String));
  });

  it("冲突后刷新，版本没变也能继续改", async () => {
    s.save.mockRejectedValueOnce(new ApiError(10409, "conflict"));
    await mount();
    await setMinutes("60");
    await click(button(c.save));
    await click(button(c.refresh));
    expect(text()).not.toContain(c.conflict);
    expect(minutesInput().value).toBe("90");
  });

  it("其他失败留在确认框，再点一次用同一个幂等键", async () => {
    s.save.mockRejectedValueOnce(new ApiError(-1, "network"));
    await mount();
    await toggle();
    await click(button(c.save));
    await click(button(c.confirmOk));
    await click(button(c.confirmOk));
    expect(s.save).toHaveBeenCalledTimes(2);
    expect(s.save.mock.calls[1]).toEqual(s.save.mock.calls[0]);
  });

  it("还没有营业设定：说明商家要先设什么，不显示表单也不重试", async () => {
    s.get.mockRejectedValue(new ApiError(10404, "not found"));
    await mount();
    expect(text()).toContain(c.missingHint);
    expect(s.get).toHaveBeenCalledTimes(1);
    expect(minutesInput()).toBeNull();
    expect(button(c.save)).toBeUndefined();
  });

  it("后付店提示要商家改方案才生效；已打开的后付项原样带回", async () => {
    s.get.mockResolvedValue({ ...current, payPolicy: "POSTPAY", postpayDeferRetailOrder: true });
    await mount();
    expect(text()).toContain(c.postpayNote);
    expect(text()).toContain(c.deferOn);
    await setMinutes("60");
    await click(button(c.save));
    expect(s.save).toHaveBeenCalledWith({ ...body, prepayDineIn: false, prepayDiningMinutes: 60, postpayDeferRetailOrder: true }, expect.any(String));
  });

  it("没有修改权限时只读", async () => {
    s.canEdit = false;
    await mount();
    expect(text()).toContain("system:industry:update");
    expect(minutesInput().disabled).toBe(true);
    expect(button(c.save)).toBeUndefined();
  });
});

it("HTTP：两个固定路径，编号在请求体，保存带 Idempotency-Key", async () => {
  await storeHttp.getFoodStoreCapability("E1", "S1");
  expect(s.post).toHaveBeenCalledWith("/ops/x/food/store-capability/get", { entityNo: "E1", storeNo: "S1" });
  await storeHttp.saveFoodStoreCapability(body, "KEY");
  expect(s.post).toHaveBeenCalledWith("/ops/x/food/store-capability/update", body, undefined, { "Idempotency-Key": "KEY" });
});

it("mock 与后端同口径：没有设定 10404，旧版本 10409", async () => {
  await expect(storeMock.getFoodStoreCapability("M901", "ST003")).rejects.toMatchObject({ code: 10404 });
  const { payPolicy, ...row } = await storeMock.getFoodStoreCapability("M901", "ST001");
  expect(payPolicy).toBe("PREPAY");
  await expect(storeMock.saveFoodStoreCapability({ ...row, prepayDineIn: true }, "K1")).resolves.toMatchObject({ prepayDineIn: true, version: row.version + 1 });
  await expect(storeMock.saveFoodStoreCapability(row, "K2")).rejects.toMatchObject({ code: 10409 });
});
