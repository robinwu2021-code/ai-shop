// @vitest-environment happy-dom
// 商家资质的到期日：打开再保存值不变，选哪天显示哪天，与运营所在的时区无关。
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Qualification } from "./types";

const state = vi.hoisted(() => ({ rows: [] as unknown[], save: vi.fn() }));
vi.mock("@/lib/api", () => ({ api: { qualifications: async () => state.rows, saveQualification: state.save, revokeQualification: vi.fn() } }));
vi.mock("@/lib/i18n", () => ({ useI18n: () => ({ locale: "zh", t: (k: string) => k }), useT: () => (k: string) => k }));
vi.mock("@/lib/notify", () => ({ notify: { success: vi.fn(), error: vi.fn() } }));
vi.mock("@/lib/use-can", () => ({ useCan: () => () => true }));

import { QualificationTab } from "@/app/merchants/qualification-tab";
import { MERCHANTS_COPY } from "@/app/merchants/copy";

const c = MERCHANTS_COPY.zh;
const originalZone = process.env.TZ;
let host: HTMLDivElement, root: Root, client: QueryClient;

/** 旧数据里同一个「2027-12-31」的几种存法 */
const STORED: [string, number][] = [
  ["商家端存的 UTC 零点", Date.UTC(2027, 11, 31)],
  ["台北浏览器存的当地零点", Date.UTC(2027, 11, 30, 16)],
  ["迪拜浏览器存的当地零点", Date.UTC(2027, 11, 30, 20)],
  ["纽约浏览器存的当地零点", Date.UTC(2027, 11, 31, 5)],
];

describe.each([["Asia/Taipei", -480], ["America/New_York", 300], ["UTC", 0]])("浏览器在 %s", (zone, offset) => {
  beforeEach(() => {
    process.env.TZ = zone;
    expect(new Date(2027, 11, 31).getTimezoneOffset(), "时区没切成功，下面的断言都不作数").toBe(offset);
    (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    host = document.createElement("div"); document.body.append(host); root = createRoot(host);
    client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
    state.save.mockReset().mockImplementation(async (v: Qualification) => { state.rows = [{ ...(state.rows[0] as object), ...v }]; });
  });
  afterEach(async () => {
    await act(async () => root.unmount()); client.clear(); host.remove();
    if (originalZone === undefined) delete process.env.TZ; else process.env.TZ = originalZone;
  });

  it.each(STORED)("★★★ %s：列表与表单都是 12-31，打开直接保存，值一毫秒都不变", async (_how, at) => {
    await query(at);
    await click(host, c.qualEdit);
    const shown = dateInput().value;
    await click(document.body, "common.save");
    expect({ form: shown, saved: state.save.mock.calls[0]![0].expireAt, list: expiryCell() })
      .toEqual({ form: "2027-12-31", saved: at, list: "2027-12-31" });
  });

  it("★★★ 改成哪天就显示哪天，存法与商家端一致；连开三次不往前跑", async () => {
    await query(STORED[1]![1]);
    for (const day of ["2028-02-29", "2028-02-29", "2028-02-29"]) {
      await click(host, c.qualEdit);
      await pick(day);
      await click(document.body, "common.save");
      expect(state.save.mock.lastCall![0].expireAt).toBe(Date.parse(day));
      expect(expiryCell()).toBe(day);
    }
  });

  it("★★ 清空 = 长期有效，发 null 不发 0", async () => {
    await query(STORED[0]![1]);
    await click(host, c.qualEdit);
    await pick("");
    await click(document.body, "common.save");
    expect(state.save.mock.calls[0]![0].expireAt).toBeNull();
    expect(expiryCell()).toBe(c.applyQualForever);
  });

  it.each(["2027/12/31", "2027-02-30"])("★★★ 写错的日期 %s 拦下来不发，不能悄悄变成长期有效或别的日子", async (bad) => {
    await query(STORED[0]![1]);
    await click(host, c.qualEdit);
    await pick(bad);
    await click(document.body, "common.save");
    expect(state.save).not.toHaveBeenCalled();
    expect(document.body.textContent).toContain(c.qualExpireInvalid);
  });
});

async function settle() {
  await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
}
async function click(scope: HTMLElement, text: string) {
  const button = [...scope.querySelectorAll("button")].find((b) => b.textContent === text);
  if (!button) throw new Error(`没有按钮 ${text}`);
  await act(async () => button.click());
  await settle();
}
async function type(input: HTMLInputElement, value: string) {
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input, value);
    input.dispatchEvent(new Event("input", { bubbles: true }));
  });
}
const dateInput = () => document.getElementById("expireAt-label")!.parentElement!.parentElement!.querySelector("input")!;
const pick = (day: string) => type(dateInput(), day);
const expiryCell = () => host.querySelectorAll("tbody td")[3]!.textContent;

async function query(expireAt: number) {
  state.rows = [{ qualNo: "Q1", merchantNo: "M1", qualType: "FOOD_PERMIT", qualName: "食品经营许可证", qualNumber: "N1", imageUrl: null, expireAt, status: "VALID" }];
  await act(async () => root.render(h(QueryClientProvider, { client }, h(QualificationTab, { c }))));
  await type(host.querySelector("input")!, "M1");
  await click(host, c.adSearch);
}
