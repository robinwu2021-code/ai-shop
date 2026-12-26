// 列表翻页：两端共用的一份。页码式 usePagePager，游标式 useCursorPager。
//
// 三件写错过的事收在这里：
//   · 旧结果作废 —— 切了筛选 / 门店，路上那次的结果、失败、finally 都不能盖到新列表上；
//   · 失败停在原页 —— 位置等这一页真的拿到了才前进，再点要的还是同一页；
//   · 失败、空、还不知道是三件事 —— 首屏接 sh-empty 的 failed / pending，往后翻接 sh-more。
//
// 触底由页面自己写一行 `onReachBottom(more)`：小程序要在页面里看见这个钩子才会派发。
import { ref, shallowRef, type Ref } from "vue";

type RowOf<P> = P extends (infer T)[] ? T : P extends { records: (infer T)[] } ? T : never;

export interface PagerOptions<P> {
  /** 这批结果属于谁（门店、登录身份）。取数期间变了就丢掉；换了之后要不要重取由页面定 */
  scope?: () => unknown;
  /** 一页到了，旧结果不会进来。随这一页带回来的别的数据在这里落 */
  onPage?: (page: P, first: boolean) => void;
  /**
   * 只留哪些行，`rows` 是已经列出来的。接口筛不了、只能端上挑的列表用：
   * 一页里一行都不留就接着往下取，到有一行或取完为止 —— 不让人点了没反应。
   */
  keep?: (row: RowOf<P>, rows: RowOf<P>[]) => boolean;
}

/** `nextOf` 给下一页的位置，没有就给 null；`seen` 是到这一页为止取回来的条数（挑掉的也算） */
function createPager<P extends unknown[] | { records: unknown[]; total?: number }, At>(
  first: At,
  fetch: (at: At) => Promise<P>,
  nextOf: (page: P, records: RowOf<P>[], at: At, seen: number) => At | null,
  { scope = () => undefined, onPage, keep }: PagerOptions<P>,
) {
  type Row = RowOf<P>;
  const rows = ref([]) as Ref<Row[]>;
  /** 接口给的总数；不给总数的一直是 0 */
  const total = ref(0);
  const hasMore = ref(false);
  /** 有请求在路上，首屏、刷新、翻页都算 */
  const loading = ref(false);
  /** 首屏有过结果没有（成功失败都算）。刷新时不会变回 false */
  const loaded = ref(false);
  /** 首屏 / 刷新没取到 */
  const failed = ref(false);
  /** 往后翻没取到。列表还在，再 more() 一次就是重试 */
  const moreFailed = ref(false);
  const error = shallowRef<unknown>(null);
  let next: At = first;
  let seen = 0;
  let serial = 0;

  async function run(restart: boolean) {
    const mine = ++serial;
    const owner = scope();
    const stale = () => mine !== serial || owner !== scope();
    let head = restart;
    loading.value = true;
    try {
      for (;;) {
        const at = head ? first : next;
        const page = await fetch(at);
        if (stale()) return;
        const records = (Array.isArray(page) ? page : page.records) as Row[];
        onPage?.(page, head);
        const list = head ? [] : [...rows.value];
        const before = list.length;
        for (const row of records) if (!keep || keep(row, list)) list.push(row);
        rows.value = list;
        total.value = Array.isArray(page) ? 0 : page.total ?? 0;
        seen = (head ? 0 : seen) + records.length;
        const following = nextOf(page, records, at, seen);
        hasMore.value = following != null;
        if (following != null) next = following;
        head = false;
        if (!keep || !hasMore.value || list.length > before) break;
      }
      failed.value = moreFailed.value = false;
      error.value = null;
    } catch (e) {
      if (stale()) return;
      (head ? failed : moreFailed).value = true;
      error.value = e;
    } finally {
      if (mine === serial) {
        loading.value = false;
        if (restart && !stale()) loaded.value = true;
      }
    }
  }

  /** 撤下列表并作废路上的请求，不去取 */
  function clear() {
    serial++;
    rows.value = [];
    total.value = 0;
    hasMore.value = loading.value = loaded.value = failed.value = moreFailed.value = false;
    error.value = null;
  }

  return {
    rows, total, hasMore, loading, loaded, failed, moreFailed, error, clear,
    /** 从第一页取，旧列表留到新的到了再换（刷新、重试） */
    load: () => run(true),
    /** 先撤下旧列表再取（换了筛选，旧的留着会让人以为就是这一组） */
    reset: () => { clear(); return run(true); },
    /** 接着取下一页 */
    more: async () => { if (!loading.value && hasMore.value) await run(false); },
  };
}

/**
 * 页码式，从 1 起。返回 `{ records, total }` 按总数判还有没有；
 * 直接返回数组（接口不给总数）就按「给满 size 条当还有」—— size 不能大过后端的上限，否则永远给不满。
 */
export function usePagePager<P extends unknown[] | { records: unknown[]; total: number }>(
  size: number, fetch: (page: number) => Promise<P>, options: PagerOptions<P> = {},
) {
  return createPager<P, number>(1, fetch, (page, records, at, seen) => {
    const more = Array.isArray(page) ? records.length >= size : records.length > 0 && seen < page.total;
    return more ? at + 1 : null;
  }, options);
}

/** 游标式。首屏不带游标，`nextCursor` 给空就是到头了 */
export function useCursorPager<
  P extends { records: unknown[]; nextCursor?: string | number | null }, C extends string | number = string,
>(fetch: (cursor?: C) => Promise<P>, options: PagerOptions<P> = {}) {
  return createPager<P, C | undefined>(
    undefined, fetch, (page) => (page.nextCursor ?? null) as C | null, options);
}
