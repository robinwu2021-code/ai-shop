// @vitest-environment happy-dom
// 可搜索下拉：搜索、过期结果、翻页、已选名称、各种状态、键盘。
import { act, createElement as h, useState } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

vi.mock("@/lib/i18n", () => ({ useI18n: () => ({ locale: "zh", t: (k: string, v?: Record<string, unknown>) => (v ? `${k}:${JSON.stringify(v)}` : k) }) }));

import { RemoteFilterSelect, RemoteMultiSelect, RemoteSelect } from "@/components/ui/remote-select";
import { ApiError } from "@/lib/api/error";
import type { OptionSource } from "@/lib/option-sources";

interface Row { no: string; name: string; off?: boolean }
type Load = OptionSource<Row>["load"];

const all: Row[] = Array.from({ length: 45 }, (_, i) => ({ no: `N${i + 1}`, name: `名称${i + 1}`, off: i === 1 }));
const search: Load = async ({ keyword = "", page, size }) => {
  const hit = all.filter((r) => r.name.includes(keyword));
  return { records: hit.slice((page - 1) * size, page * size), total: hit.length, page, size };
};
const source = (load: Load = search, find?: OptionSource<Row>["find"]): OptionSource<Row> => ({
  entity: "row", load, find, option: (r) => ({ value: r.no, label: r.name, disabled: r.off }),
});

let host: HTMLDivElement, root: Root, client: QueryClient;
beforeEach(() => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
});
afterEach(async () => { await act(async () => root.unmount()); client.clear(); host.remove(); });

const wait = (ms = 20) => act(async () => { await new Promise((r) => setTimeout(r, ms)); });
/** act 退出时才真正渲染，所以防抖到点之后再给一拍取数 */
const debounce = async () => { await wait(350); await wait(); };
const trigger = () => host.querySelector<HTMLButtonElement>("button[aria-haspopup=listbox]")!;
const input = () => document.querySelector<HTMLInputElement>("input[role=combobox]")!;
const options = () => [...document.querySelectorAll<HTMLElement>("[role=option]")];
const values = () => options().map((o) => o.dataset.value).filter(Boolean);
const click = async (el: Element) => { await act(async () => (el as HTMLElement).click()); await wait(); };
const type = async (v: string) => act(async () => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input(), v);
  input().dispatchEvent(new Event("input", { bubbles: true }));
});
const key = async (k: string, init: KeyboardEventInit = {}) => {
  await act(async () => { input().dispatchEvent(new KeyboardEvent("keydown", { key: k, bubbles: true, cancelable: true, ...init })); });
  await wait();
};

async function single(src: OptionSource<Row>, initial = "") {
  const onChange = vi.fn();
  function Host() {
    const [value, set] = useState(initial);
    return h(RemoteSelect<Row>, { source: src, value, placeholder: "请选", onChange: (v: string, row?: Row) => { onChange(v, row); set(v); } });
  }
  await act(async () => root.render(h(QueryClientProvider, { client }, h(Host))));
  await wait();
  return onChange;
}

it("停顿后才查，只查最后那个词；选中交回编号与整行，并显示名称", async () => {
  const load = vi.fn(search);
  const onChange = await single(source(load));
  expect(load).not.toHaveBeenCalled(); // 没打开就不取
  await click(trigger());
  await type("名"); await type("名称4"); await type("名称44");
  expect(values()).toEqual([]); // 词已经变了，旧候选不给选
  await debounce();
  expect(load.mock.calls.map(([q]) => q.keyword)).toEqual([undefined, "名称44"]);
  expect(values()).toEqual(["N44"]);
  await click(options()[0]);
  expect(onChange).toHaveBeenCalledWith("N44", all[43]);
  expect(trigger().textContent).toContain("名称44");
});

it("先发的查询晚到，不盖住后发的结果", async () => {
  let late!: () => void;
  const load: Load = (q) => (q.keyword === "名称1"
    ? new Promise((r) => { late = () => r({ records: [all[0]], total: 1, page: 1, size: 20 }); }) : search(q));
  await single(source(load));
  await click(trigger());
  await type("名称1"); await debounce();
  await type("名称30"); await debounce();
  expect(values()).toEqual(["N30"]);
  await act(async () => late()); await wait();
  expect(values()).toEqual(["N30"]);
});

it("逐页加载到底，跨页重复的只列一次；某一页失败可以再点", async () => {
  let broken = true;
  const load: Load = async (q) => {
    if (q.page === 3 && broken) throw new Error("断了");
    const p = await search(q);
    return q.page === 2 ? { ...p, records: [all[19], ...p.records.slice(1)] } : p;
  };
  await single(source(load));
  await click(trigger());
  expect(values()).toHaveLength(20);
  await click(options().at(-1)!);
  expect(values()).toHaveLength(39);
  await click(options().at(-1)!);
  expect(options().at(-1)!.textContent).toContain("picker.moreFailed");
  expect(values()).toHaveLength(39);
  broken = false;
  await click(options().at(-1)!);
  expect(values()).toContain("N45");
  expect(options().at(-1)!.dataset.value).toBe("N45");
});

it("已选的不在当前结果里也显示名称；查不到就显示编号", async () => {
  const find = vi.fn(async (no: string) => all.find((r) => r.no === no));
  await single(source(search, find), "N45");
  expect(trigger().textContent).toContain("名称45");
  await click(trigger());
  expect(values()).not.toContain("N45");
  await act(async () => root.render(h(QueryClientProvider, { client }, h(RemoteSelect<Row>, { source: source(search, find), value: "GONE", onChange: vi.fn() }))));
  await wait();
  expect(trigger().textContent).toContain("GONE");
});

it("没有候选、取数失败可重试、没有权限三种说法不同", async () => {
  let mode: "empty" | "fail" | "deny" = "fail";
  const load: Load = async (q) => {
    if (mode === "fail") throw new Error("网络断开");
    if (mode === "deny") throw new ApiError(10403, "no");
    return { records: [], total: 0, page: q.page, size: q.size };
  };
  await single(source(load));
  await click(trigger());
  const alert = () => document.querySelector("[role=alert]");
  expect(alert()!.textContent).toContain("网络断开");
  mode = "empty";
  await click(alert()!.querySelector("button")!);
  expect(alert()).toBeNull();
  expect(document.querySelector("[role=status]")!.textContent).toBe("picker.empty");
  mode = "deny";
  await type("x"); await debounce();
  expect(alert()!.textContent).toBe("picker.forbidden");
  expect(alert()!.querySelector("button")).toBeNull();
});

it("键盘：上下移动、回车选中，跳不进不可选的，拼音组字时的回车不算", async () => {
  const onChange = await single(source());
  await click(trigger());
  await key("ArrowDown"); await key("Enter");
  expect(onChange).not.toHaveBeenCalled(); // N2 不可选
  await key("ArrowDown");
  await key("Enter", { isComposing: true });
  expect(onChange).not.toHaveBeenCalled();
  expect(input().getAttribute("aria-activedescendant")).toBe(options()[2].id);
  await key("Enter");
  expect(onChange).toHaveBeenCalledWith("N3", all[2]);
});

it("键盘走到最后一行回车就是继续加载", async () => {
  await single(source());
  await click(trigger());
  await key("ArrowUp"); await key("Enter");
  expect(values()).toHaveLength(40);
});

it("可以清空", async () => {
  const onChange = await single(source(), "N3");
  await click(trigger());
  await click([...document.querySelectorAll("button")].find((b) => b.textContent === "picker.clear")!);
  expect(onChange).toHaveBeenCalledWith("", undefined);
});

it("多选：逐个增减、保持顺序、面板不收起，名称可以由页面给", async () => {
  const onChange = vi.fn();
  function Host() {
    const [v, set] = useState(["OLD"]);
    return h(RemoteMultiSelect<Row>, { source: source(), values: v, knownNames: { OLD: "原有的" }, onChange: (x: string[]) => { onChange(x); set(x); } });
  }
  await act(async () => root.render(h(QueryClientProvider, { client }, h(Host))));
  expect(host.querySelector("li")!.textContent).toBe("原有的");
  await click(trigger());
  await click(options()[2]); await click(options()[0]);
  expect(onChange).toHaveBeenLastCalledWith(["OLD", "N3", "N1"]);
  await click(options()[2]);
  expect(onChange).toHaveBeenLastCalledWith(["OLD", "N1"]);
  await click(host.querySelector('button[aria-label^="picker.remove"]')!);
  expect(onChange).toHaveBeenLastCalledWith(["N1"]);
});

it("筛选回显用名称，清除即清空", () => {
  const onChange = vi.fn();
  const chip = RemoteFilterSelect.toChip({ value: "N1", chipLabel: "名称1", onChange, "aria-label": "按商家筛选" });
  expect(chip!.label).toBe("名称1");
  chip!.clear();
  expect(onChange).toHaveBeenCalledWith("");
  expect(RemoteFilterSelect.toChip({ value: "", onChange })).toBeNull();
});
