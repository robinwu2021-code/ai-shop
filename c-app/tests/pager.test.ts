/** 两端共用的翻页（packages/ui/src/pager.ts）、「加载更多」那一行、宽屏内层滚动的触底。 */
import { describe, expect, it, vi } from "vitest";
import { mount } from "@vue/test-utils";
import { useCursorPager, usePagePager } from "@ai-shop/ui/pager";
import { relayInnerReachBottom } from "@ai-shop/ui/scroll";
import ShMore from "@ai-shop/ui/components/sh-more.vue";

const range = (n: number) => Array.from({ length: n }, (_, i) => i + 1);
function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((a, b) => { resolve = a; reject = b; });
  return { promise, resolve, reject };
}
/** 有总数的后端 */
const paged = (all: number[], size: number) => vi.fn(async (page: number) =>
  ({ records: all.slice((page - 1) * size, page * size), total: all.length }));

describe("页码式", () => {
  it("有总数：翻到最后一条就停，不多要一页", async () => {
    const fetch = paged(range(40), 20);
    const p = usePagePager(20, fetch);
    await p.load();
    expect(p.total.value).toBe(40);
    expect(p.hasMore.value).toBe(true);
    await p.more();
    await p.more();
    expect(p.rows.value).toEqual(range(40));
    expect(fetch.mock.calls.map(([n]) => n)).toEqual([1, 2]);
  });

  it("没总数：一页给满了就当还有", async () => {
    const all = range(25);
    const p = usePagePager(20, async (page) => all.slice((page - 1) * 20, page * 20));
    await p.load();
    expect(p.hasMore.value).toBe(true);
    await p.more();
    expect(p.hasMore.value).toBe(false);
    expect(p.rows.value).toHaveLength(25);
  });

  it("总数虚高、后面其实没有了：空页就停", async () => {
    const p = usePagePager(20, async (page) => ({ records: page === 1 ? [1] : [], total: 9 }));
    await p.load();
    await p.more();
    expect(p.hasMore.value).toBe(false);
  });

  it("翻页失败停在原页：列表还在，再点要的是同一页", async () => {
    const fetch = paged(range(30), 20);
    const p = usePagePager(20, fetch);
    await p.load();
    fetch.mockRejectedValueOnce(new Error("断网"));
    await p.more();
    expect(p.rows.value).toHaveLength(20);
    expect(p.moreFailed.value).toBe(true);
    expect(p.failed.value).toBe(false);
    expect((p.error.value as Error).message).toBe("断网");
    await p.more();
    expect(fetch.mock.calls.map(([n]) => n)).toEqual([1, 2, 2]);
    expect(p.moreFailed.value).toBe(false);
    expect(p.error.value).toBeNull();
    expect(p.rows.value).toHaveLength(30);
  });

  it("首屏失败不当成空；重试成功后清掉", async () => {
    const fetch = vi.fn().mockRejectedValueOnce({ code: 10404 }).mockResolvedValue([1]);
    const p = usePagePager<number[]>(20, fetch);
    await p.load();
    expect([p.loaded.value, p.failed.value]).toEqual([true, true]);
    expect(p.error.value).toEqual({ code: 10404 });
    await p.load();
    expect([p.failed.value, p.rows.value]).toEqual([false, [1]]);
  });

  it("正在取时再触底，不重复要", async () => {
    const slow = deferred<{ records: number[]; total: number }>();
    const fetch = vi.fn().mockResolvedValueOnce({ records: [1], total: 2 }).mockReturnValueOnce(slow.promise);
    const p = usePagePager<{ records: number[]; total: number }>(1, fetch);
    await p.load();
    const more = p.more();
    void p.more();
    slow.resolve({ records: [2], total: 2 });
    await more;
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(p.rows.value).toEqual([1, 2]);
  });
});

describe("旧结果作废", () => {
  it("先发后到的首屏不盖新的，也不提前结束新的加载", async () => {
    const [old, now] = [deferred<number[]>(), deferred<number[]>()];
    const fetch = vi.fn().mockReturnValueOnce(old.promise).mockReturnValueOnce(now.promise);
    const p = usePagePager<number[]>(20, fetch);
    const a = p.load();
    const b = p.load();
    old.resolve([1]);
    await a;
    expect([p.loading.value, p.loaded.value, p.rows.value]).toEqual([true, false, []]);
    now.resolve([2]);
    await b;
    expect([p.loading.value, p.loaded.value, p.rows.value]).toEqual([false, true, [2]]);
  });

  it("翻页途中换了条件：迟到的那一页、迟到的失败都不算数", async () => {
    const slow = deferred<number[]>();
    const fetch = vi.fn().mockResolvedValueOnce([1]).mockReturnValueOnce(slow.promise).mockResolvedValueOnce([9]);
    const p = usePagePager<number[]>(1, fetch);
    await p.load();
    const more = p.more();
    await p.reset();
    slow.reject(new Error("迟到"));
    await more;
    expect(p.rows.value).toEqual([9]);
    expect([p.moreFailed.value, p.error.value]).toEqual([false, null]);
  });

  it("取数期间门店 / 登录身份变了：结果丢掉，附带的数据也不落", async () => {
    let store = "S1";
    const slow = deferred<number[]>();
    const onPage = vi.fn();
    const p = usePagePager(20, () => slow.promise, { scope: () => store, onPage });
    const a = p.load();
    store = "S2";
    slow.resolve([1]);
    await a;
    expect([p.rows.value, p.loading.value, p.loaded.value]).toEqual([[], false, false]);
    expect(onPage).not.toHaveBeenCalled();
  });
});

describe("旧列表留不留由页面选", () => {
  async function busy(act: "load" | "reset" | "clear") {
    const p = usePagePager<number[]>(1, vi.fn().mockResolvedValueOnce([1]).mockReturnValue(new Promise(() => {})));
    await p.load();
    void p[act]();
    return p;
  }
  it("load 留着旧的等新的", async () => {
    const p = await busy("load");
    expect([p.rows.value, p.loaded.value, p.loading.value]).toEqual([[1], true, true]);
  });
  it("reset 先撤下来，并且说「还不知道」而不是「没有」", async () => {
    const p = await busy("reset");
    expect([p.rows.value, p.loaded.value, p.loading.value, p.hasMore.value]).toEqual([[], false, true, false]);
  });
  it("clear 只撤下来，不去取", async () => {
    const p = await busy("clear");
    expect([p.rows.value, p.loaded.value, p.loading.value]).toEqual([[], false, false]);
  });
});

describe("游标式", () => {
  it("首屏不带游标；失败后还是那个游标；给 null 就到头", async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce({ records: ["a"], nextCursor: "c1" })
      .mockRejectedValueOnce(new Error("x"))
      .mockResolvedValueOnce({ records: ["b"], nextCursor: null });
    const p = useCursorPager<{ records: string[]; nextCursor: string | null }>(fetch);
    await p.load();
    await p.more();
    await p.more();
    await p.more();
    expect(fetch.mock.calls.map(([c]) => c)).toEqual([undefined, "c1", "c1"]);
    expect(p.rows.value).toEqual(["a", "b"]);
    expect(p.hasMore.value).toBe(false);
  });
});

describe("只留一部分行", () => {
  it("一页一行不留就接着取，直到有一行；下次从停下的地方接着", async () => {
    const fetch = paged(range(8), 2);
    const p = usePagePager(2, fetch, { keep: (n) => n === 5 || n === 8 });
    await p.load();
    expect([p.rows.value, fetch.mock.calls.length, p.hasMore.value]).toEqual([[5], 3, true]);
    await p.more();
    expect([p.rows.value, p.hasMore.value]).toEqual([[5, 8], false]);
  });
  it("全翻完也没有：停下，算取到过", async () => {
    const p = usePagePager(2, paged(range(5), 2), { keep: () => false });
    await p.load();
    expect([p.rows.value, p.loaded.value, p.hasMore.value]).toEqual([[], true, false]);
  });
  it("已经列出来的行拿得到，用来去重", async () => {
    const pages = [{ records: [1, 2], nextCursor: "x" }, { records: [2, 3], nextCursor: null }];
    const p = useCursorPager(async (c?: string) => pages[c ? 1 : 0]!, { keep: (n, rows) => !rows.includes(n) });
    await p.load();
    await p.more();
    expect(p.rows.value).toEqual([1, 2, 3]);
  });
});

it("onPage 说得出是不是首屏", async () => {
  const seen: [number, boolean][] = [];
  const p = usePagePager(1, paged([1, 2], 1), { onPage: (page, first) => seen.push([page.records[0]!, first]) });
  await p.load();
  await p.more();
  expect(seen).toEqual([[1, true], [2, false]]);
});

describe("sh-more", () => {
  const show = (props: Record<string, unknown>) => mount(ShMore, { props, global: { mocks: { $t: (k: string) => k } } });
  it("还有 → 加载更多，点了就取；取的时候点不动", async () => {
    const w = show({ hasMore: true });
    await w.find(".sh-link").trigger("tap");
    expect(w.emitted("more")).toHaveLength(1);
    await w.setProps({ loading: true });
    expect(w.text()).toBe("common.loading");
    expect(w.find(".sh-link").exists()).toBe(false);
  });
  it("没取到 → 说一声，点重试再取", async () => {
    const w = show({ hasMore: true, failed: true });
    expect(w.text()).toContain("common.loadFailed");
    await w.find(".sh-link").trigger("tap");
    expect(w.emitted("more")).toHaveLength(1);
  });
  it("到头了：给了话就说，没给就不占地方", () => {
    expect(show({ hasMore: false, end: "没了" }).text()).toBe("没了");
    expect(show({ hasMore: false }).find("view").exists()).toBe(false);
  });
});

describe("宽屏 H5：内层滚到底也算触底", () => {
  it("到底派发一次；停在底部继续滚不重复；列表变长或离开再回来才再派", () => {
    const publish = vi.fn();
    vi.stubGlobal("UniViewJSBridge", { publishHandler: publish });
    const el = document.createElement("div");
    let height = 1000;
    Object.defineProperties(el, { scrollHeight: { get: () => height }, clientHeight: { get: () => 400 } });
    relayInnerReachBottom(el);
    const to = (y: number) => { el.scrollTop = y; el.dispatchEvent(new Event("scroll")); };
    to(100);
    expect(publish).not.toHaveBeenCalled();
    to(560);
    to(600);
    expect(publish.mock.calls).toEqual([["onReachBottom", {}]]);
    height = 2000;
    to(1600);
    expect(publish).toHaveBeenCalledTimes(2);
    to(100);
    to(1600);
    expect(publish).toHaveBeenCalledTimes(3);
    vi.unstubAllGlobals();
  });
});
