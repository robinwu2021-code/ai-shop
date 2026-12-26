import { ref, watch } from "vue";
import { api } from "@/api";
import type { Goods } from "@shared/types";

const SIZE = 50;

/**
 * 选货弹层的取数：后端按标题搜、一页一页往下翻。活动选货与平台活动报名共用。
 * 一次要 100 件实得 50（后端封顶），端上再搜只搜得到那 50 件 —— 第 51 件起选不到，也不报错。
 */
export function useGoodsSearch(status?: "ON_SALE") {
  const keyword = ref("");
  const rows = ref<Goods[]>([]);
  /** 见过的货名。换了关键词列表就换了，已选那件的名字还得显示得出来 */
  const titles = ref<Record<string, string>>({});
  const loading = ref(false);
  const loaded = ref(false);
  const failed = ref(false);
  const hasMore = ref(false);
  let page = 1;
  let serial = 0;
  let timer: ReturnType<typeof setTimeout> | undefined;

  async function load(next = false) {
    if (next && (loading.value || !hasMore.value)) return;
    const mine = ++serial;
    loading.value = true;
    try {
      const requested = next ? page + 1 : 1;
      const res = await api.mGoodsList({ status, keyword: keyword.value.trim() || undefined, page: requested, size: SIZE });
      if (mine !== serial) return;
      rows.value = next ? [...rows.value, ...res.records] : res.records;
      for (const g of res.records) titles.value[g.goodsNo] = g.title;
      page = requested;
      hasMore.value = res.records.length > 0 && rows.value.length < res.total;
      failed.value = false;
    } catch {
      if (mine === serial) failed.value = true;
    } finally {
      if (mine === serial) {
        loading.value = false;
        loaded.value = true;
      }
    }
  }

  watch(keyword, () => {
    clearTimeout(timer);
    serial++; // 关键词一变，路上那次的结果就不算数了
    loading.value = false;
    loaded.value = false;
    rows.value = [];
    hasMore.value = false;
    timer = setTimeout(() => void load(), 300);
  });

  return { keyword, rows, titles, loaded, failed, hasMore, load };
}
