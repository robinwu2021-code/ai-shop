import { ref, watch } from "vue";
import { api } from "@/api";
import { usePagePager } from "@ai-shop/ui/pager";

const SIZE = 50;

/**
 * 选货弹层的取数：后端按标题搜、一页一页往下翻。活动选货与平台活动报名共用。
 * 一次要 100 件实得 50（后端封顶），端上再搜只搜得到那 50 件 —— 第 51 件起选不到，也不报错。
 */
export function useGoodsSearch(status?: "ON_SALE") {
  const keyword = ref("");
  /** 见过的货名。换了关键词列表就换了，已选那件的名字还得显示得出来 */
  const titles = ref<Record<string, string>>({});
  let timer: ReturnType<typeof setTimeout> | undefined;

  const pager = usePagePager(SIZE, (page) => api.mGoodsList({
    status, keyword: keyword.value.trim() || undefined, page, size: SIZE,
  }), { onPage: (page) => { for (const g of page.records) titles.value[g.goodsNo] = g.title; } });

  watch(keyword, () => {
    clearTimeout(timer);
    pager.clear(); // 关键词一变，路上那次的结果就不算数了
    timer = setTimeout(() => void pager.load(), 300);
  });

  return { ...pager, keyword, titles };
}
