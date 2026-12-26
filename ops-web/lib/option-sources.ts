// 可搜索下拉的候选从哪来。一种对象一份，页面不再各写各的「取前 100 条」。
import { storeStateOf } from "@ai-shop/core/store-state";
import { api } from "@/lib/api";
import { money } from "@/lib/utils";
import type { Community, Coupon, Merchant, Page, ProductGoods, Sku, StoreGovern } from "@/lib/types";

export interface RemoteOption {
  value: string;
  label: string;
  disabled?: boolean;
}

export interface OptionSource<T> {
  /** 选的是什么。名称缓存按它分，同一家商家在哪个下拉里都是同一个名字 */
  entity: string;
  /** 固定的筛选条件（状态、所属商家…），不同条件的结果分开缓存 */
  scope?: Record<string, string>;
  load: (q: { keyword?: string; page: number; size: number }) => Promise<Page<T>>;
  /** 返回 null = 这一行不列出来 */
  option: (row: T) => RemoteOption | null;
  /** 按编号查一条，用来显示已选项的名称 */
  find?: (value: string) => Promise<T | undefined>;
}

/** 编号精确匹配：后端的关键词是模糊查，M1 会带出 M10 */
const exact = <T>(rows: Promise<Page<T>>, hit: (row: T) => boolean) => rows.then((p) => p.records.find(hit));

export const merchantSource = (scope: { status?: string } = {}): OptionSource<Merchant> => ({
  entity: "merchant", scope,
  load: (q) => api.listMerchants({ ...q, ...scope }),
  option: (m) => ({ value: m.merchantNo, label: m.name }),
  find: (no) => exact(api.listMerchants({ keyword: no, showArchived: true, size: 100 }), (m) => m.merchantNo === no),
});

/** 一家商家名下的门店。已被压下、已关店的列出来但不能选：重复压一次后端会拒 */
export const operableStoreSource = (merchantNo: string): OptionSource<StoreGovern> => ({
  entity: "store", scope: { merchantNo },
  load: (q) => api.listStores({ ...q, merchantNo }),
  option: (s) => {
    const { offline, lifecycle } = storeStateOf(s);
    return { value: s.storeNo, label: `${s.name} · ${s.storeNo}`, disabled: offline || lifecycle === "CLOSED" };
  },
  find: (no) => exact(api.listStores({ keyword: no, size: 100 }), (s) => s.storeNo === no),
});

export const communitySource: OptionSource<Community> = {
  entity: "community",
  load: (q) => api.listCommunities(q),
  option: (x) => ({ value: x.communityNo, label: x.name }),
  // 已选的可能后来关了城或归档了，名称仍要查得到
  find: (no) => exact(api.listCommunities({ keyword: no, showClosed: true, showArchived: true, size: 200 }), (x) => x.communityNo === no),
};

/** 楼栋挂在哪个小区下：楼栋自己不列，归属只做两层 */
export const buildingParentSource: OptionSource<Community> = {
  ...communitySource, scope: { only: "parents" },
  option: (x) => {
    const street = x.regionPath?.split(" / ").pop();
    return x.parentNo ? null : { value: x.communityNo, label: street ? `${x.name} · ${street}` : x.name };
  },
};

export const onSaleGoodsSource: OptionSource<ProductGoods> = {
  entity: "goods", scope: { status: "ON_SALE" },
  load: (q) => api.listGoods({ ...q, status: "ON_SALE" }),
  option: (g) => ({ value: g.goodsNo, label: `${g.title.zh} · ${g.merchantName}` }),
};

export const onSaleSkuSource: OptionSource<Sku> = {
  entity: "sku", scope: { status: "ON_SALE" },
  load: (q) => api.listSkus({ ...q, status: "ON_SALE" }),
  option: (s) => ({ value: s.skuNo, label: s.title.zh }),
  find: (no) => exact(api.listSkus({ skuNo: no }), (s) => s.skuNo === no),
};

/** 代客下单挑规格：带上价格与库存 */
export const proxySkuSource = (merchantNo: string, stockLeft: (n: number) => string): OptionSource<Sku> => ({
  entity: "proxy-sku", scope: { merchantNo },
  load: (q) => api.listSkus({ ...q, merchantNo, status: "ON_SALE" }),
  option: (s) => ({ value: s.skuNo, label: `${s.title.zh} · ${money(s.prices.CN ?? 0)} · ${stockLeft(s.stock)}` }),
});

export const activeCouponSource: OptionSource<Coupon> = {
  entity: "coupon", scope: { status: "ACTIVE" },
  load: (q) => api.listCoupons({ ...q, status: "ACTIVE" }),
  option: (x) => ({ value: x.couponNo, label: x.name }),
  // 绑定之后券可能停了、归档了，名称仍要查得到
  find: (no) => exact(api.listCoupons({ keyword: no, showArchived: true, size: 200 }), (x) => x.couponNo === no),
};
