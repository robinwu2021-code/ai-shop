"use client";

// 商品管理（矩阵 P-3.2）：商品池列表 + 只读详情。
//
// 多语言文案审核（P-3.2.5）**不单独成页**：它是商品详情里的一段（三语 + 回落提示）。
// 拆出去会变成「审文案时看不到商品本身」。
//
// 写动作四个，各自一次确认：规格过审、规格驳回、规格强制下架、整件强制下架。
// 前三个虽然从规格行上点，后端都解析到父商品再执行，所以确认框里一律写明作用于整件商品。
import { useMemo, useState } from "react";
import { useSearchParams } from "next/navigation";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { merchantSource } from "@/lib/option-sources";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { money } from "@/lib/utils";
import { MARKETS, type GoodsSkuRow, type ProductGoods, type Sku } from "@/lib/types";
import { SkuStatusBadge, useSkuStatusMap } from "@/components/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field, FieldGrid } from "@/components/ui/drawer";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { IdCell } from "@/components/ui/misc";
import { PagedTable } from "@/components/ui/paged-table";
import { RemoteFilterSelect, useOptionNames } from "@/components/ui/remote-select";
import { Toolbar } from "@/components/ui/toolbar";
import type { ProductsCopy } from "./copy";

const MERCHANTS = merchantSource();

export function GoodsTab({ c, canAudit }: { c: ProductsCopy; canAudit: boolean }) {
  const qc = useQueryClient();
  const { confirm, dialog } = useConfirm();
  const statusMap = useSkuStatusMap();
  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [status, setStatus] = useState("");
  /** 商品池按商家/类目筛选（P-3.2）。两个维度都是 mock 早就支持的过滤条件，此前只是没接 UI。 */
  const [merchantFilter, setMerchantFilter] = useState("");
  const [categoryFilter, setCategoryFilter] = useState("");
  const [current, setCurrent] = useState<ProductGoods | null>(null);

  const sp = useSearchParams();
  const [storeCleared, setStoreCleared] = useState(false);
  /*
   * 门店商品投影（P-11.2.1e）走 URL 参数，从门店详情跳过来。
   * 后端与 SkuQ 早就支持 storeNo（行上多 storeOnSale、sku 多 storeStock），
   * **只是没有任何地方发它** —— 又一个死参数。
   */
  const storeNo = storeCleared ? "" : (sp.get("storeNo") ?? "");

  const cats = useQuery({ queryKey: ["categories"], queryFn: () => api.listCategories() });
  const merchantName = useOptionNames(MERCHANTS, merchantFilter ? [merchantFilter] : [])[merchantFilter];
  const goodsQ = { keyword, status, merchantNo: merchantFilter, categoryNo: categoryFilter,
                   storeNo: storeNo || undefined, page, size };
  const goodsList = useQuery({ queryKey: ["goods-pool", goodsQ], queryFn: () => api.listGoods(goodsQ) });

  /** 几个动作成功后都一样：刷新受影响的列表、收起详情（它显示的已是旧状态） */
  const done = (toast: string) => {
    for (const key of ["skus", "goods-pool", "oversell", "categories"]) qc.invalidateQueries({ queryKey: [key] });
    setCurrent(null);
    notify.success(toast);
  };

  /** 从规格行上点，作用于整件商品 —— 不说出来，运营会以为自己只动了一个规格 */
  const skuTarget = (g: ProductGoods, s: GoodsSkuRow) =>
    `${g.title.zh} · ${s.skuNo}${s.spec ? ` · ${s.spec}` : ""} ${c.skuScopeWarn}`;

  const auditSku = async (s: GoodsSkuRow, pass: boolean, reason?: string) => {
    const r = await api.auditSku(s.skuNo, pass, reason);
    done(r.status === "ON_SALE" ? c.toastApproved : c.toastRejected);
  };
  const approveSku = (g: ProductGoods, s: GoodsSkuRow) => void confirm({
    title: c.confirmSkuApproveTitle, desc: skuTarget(g, s),
    confirmText: c.btnConfirmApprove,
    action: () => auditSku(s, true),
  });
  const rejectSku = (g: ProductGoods, s: GoodsSkuRow) => void confirm({
    title: c.confirmSkuRejectTitle, desc: skuTarget(g, s),
    danger: true, requireReason: true, reasonHint: c.reasonPlaceholder,
    confirmText: c.btnConfirmReject,
    action: (reason) => auditSku(s, false, reason),
  });
  const forceOffSku = (g: ProductGoods, s: GoodsSkuRow) => void confirm({
    title: c.confirmSkuForceOffTitle, desc: skuTarget(g, s),
    danger: true, requireReason: true, reasonHint: c.reasonPlaceholder,
    confirmText: c.btnConfirmForceOff,
    action: async (reason) => {
      await api.forceOffSku(s.skuNo, reason);
      done(c.toastForcedOff);
    },
  });
  /*
   * goods 级强制下架 —— **已接真后端** `POST /ops/goods/force-off`。
   *
   * 与上面那个 sku 级的 forceOffSku 的差别**不在作用范围**（两者都作用于整件商品，
   * 后端把 skuNo 解析到父商品再执行），而在**撤不撤过审**：
   *   - 这个：撤销过审 → 商品回到 REJECTED，商家必须改完重新提审
   *   - sku 级：只压下架、保留过审结论 → 商家处理完自己点一下就能回来
   *
   * 上一版注释写的是「那个只是把一个规格下架」—— 那是照着 mock 层那台
   * 不存在的 SKU 状态机写的，真库 `prd_sku` 没有状态列。
   */
  const forceOffGoods = (g: ProductGoods) => void confirm({
    title: fill(c.confirmGoodsForceOffTitle, { name: g.title.zh }),
    desc: `${g.goodsNo} ${c.forceOffGoodsHint}`,
    // 原因原样进商家 B 端 —— 空原因等于让商家猜，猜不到就会反复重提
    danger: true, requireReason: true, reasonHint: c.reasonPlaceholder,
    confirmText: c.btnConfirmForceOffGoods,
    action: async (reason) => {
      await api.forceOffGoods(g.goodsNo, reason);
      done(c.toastGoodsForcedOff);
    },
  });

  /**
   * 类目筛选项拍平成一层，带父类目面包屑——三级树摊平成下拉选不了「选中任意一层」，
   * 而运营真正想筛的往往是叶子类目（如"叶菜"），面包屑让人不用记编号也能认出是哪条枝。
   */
  const categoryOptions = useMemo(() => {
    const all = (cats.data?.records ?? []).filter((cat) => !cat.archivedAt);
    const nameOf = (no?: string) => all.find((x) => x.categoryNo === no)?.name;
    return all.map((cat) => ({
      value: cat.categoryNo,
      label: cat.parentNo ? `${nameOf(cat.parentNo)} / ${cat.name}` : cat.name,
    }));
  }, [cats.data]);

  const goodsColumns: Column<ProductGoods>[] = [
    {
      header: c.colSkuNo,
      cell: (g) => <IdCell value={g.goodsNo} />,
      numeric: true, align: "start",
    },
    { header: c.colTitle, cell: (g) => g.title.zh, className: "whitespace-normal", width: "16rem" },
    { header: c.colMerchant, cell: (g) => g.merchantName },
    { header: c.colCategory, cell: (g) => g.categoryName ?? <span className="text-muted-foreground">—</span> },
    {
      // 一个商品可能有好几个规格，列表只给"起价"——每个市场取全部 sku 里最低的那个价
      // B6：缺任一市场的价格不能上架，所以要能一眼看出缺哪个（只要有一个 sku 缺，这里就标出来）
      header: c.colPricing,
      cell: (g) => (
        <span className="flex gap-1">
          {MARKETS.map((m) => {
            const prices = g.skus.map((s) => s.prices[m]).filter((p): p is number => p !== undefined);
            return prices.length === 0
              ? <Badge key={m} tone="danger">{fill(c.priceMissing, { m })}</Badge>
              : <span key={m} className="tabular-nums text-muted-foreground">{m} {fill(c.priceFrom, { v: money(Math.min(...prices)) })}</span>;
          })}
        </span>
      ),
    },
    {
      header: c.colI18n,
      /*
       * 缺译要看得见（否则永远没人补），但**不是警告** ——
       * 它按 R9 回落到 zh，不拦上架；而同一行右边的「缺价」是真的拦。
       * 两件事都用徽章的话，一屏十行、二十个徽章，真正卡住上架的那个就淹了。
       *
       * 齐全的一格**留空**：这一列存在的意义是「谁还缺」，
       * 给每一行都写一句「齐全」等于让人在满屏字里找那几个不一样的。
       */
      cell: (g) => {
        const missing = (["en", "ar"] as const).filter((k) => !g.title[k]);
        return missing.length ? (
          <span className="txt-caption text-muted-foreground">
            {fill(c.i18nMissing, { langs: missing.join(" / ") })}
          </span>
        ) : null;
      },
    },
    { header: c.colSkuCount, cell: (g) => g.skus.length, numeric: true },
    /*
     * 门店投影的两列只在带 storeNo 时出现。**语义与主体级不同源**：
     * storeOnSale=null 表示「未按店管理」（跟随主体级），不是「未上架」；
     * storeStock 同理 —— 有任意店级行才算按店管理，没有行的店视为 0，不回退总量。
     * 混在一起看会把「这家店没配」读成「这家店没货」。
     */
    ...(storeNo ? [{
      header: c.colStoreOnSale,
      cell: (g: ProductGoods) => (g.storeOnSale == null
        ? <span className="text-muted-foreground">{c.storeUnmanaged}</span>
        : <Badge tone={g.storeOnSale ? "success" : "muted"}>
            {g.storeOnSale ? c.storeOnSaleYes : c.storeOnSaleNo}
          </Badge>),
    }, {
      header: c.colStoreStock,
      numeric: true,
      cell: (g: ProductGoods) => {
        const vals = g.skus.map((k) => k.storeStock).filter((v) => v != null) as number[];
        return vals.length === 0
          ? <span className="text-muted-foreground">{c.storeUnmanaged}</span>
          : vals.reduce((a, b) => a + b, 0);
      },
    }] : []),
    { header: c.colStatus, cell: (g) => <SkuStatusBadge value={g.status as Sku["status"]} /> },
    {
      header: c.colActions,
      cell: (g) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setCurrent(g)}>
            {g.status === "PENDING" && canAudit ? c.actionAudit : c.actionView}
          </Button>
          <RowActions actions={[
            canAudit && g.status === "ON_SALE" && { label: c.btnForceOffGoods, danger: true, onSelect: () => forceOffGoods(g) },
          ]} />
        </div>
      ),
    },
  ];

  return (
    <>
      {storeNo && (
        // 从门店详情带过来的筛选：**必须显式回显 + 给得掉的出口**，
        // 否则看到的是一份少了很多商品的池子，而页面上没有线索说明为什么
        <div className="mb-3">
          <Button size="sm" variant="outline" onClick={() => { setStoreCleared(true); setPage(1); }}>
            {fill(c.storeFilterChip, { no: storeNo })} · {c.storeFilterClear}
          </Button>
        </div>
      )}

      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchSku}>
        <RemoteFilterSelect source={MERCHANTS} aria-label={c.filterMerchant} value={merchantFilter} chipLabel={merchantName} onChange={(v) => { setMerchantFilter(v); setPage(1); }} placeholder={c.filterMerchantAll} />
        <FilterSelect aria-label={c.filterCategory} value={categoryFilter} onChange={(v) => { setCategoryFilter(v); setPage(1); }} options={categoryOptions} allLabel={c.filterCategoryAll} />
        <FilterSelect aria-label={c.filterStatus} value={status} onChange={(v) => { setStatus(v); setPage(1); }} options={statusMap} allLabel={c.filterStatusAll} />
      </Toolbar>
      <PagedTable
        query={goodsList}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={goodsList.isLoading}
        columns={goodsColumns}
        rowKey={(g) => g.goodsNo}
        empty={c.emptySku}
      />

      {/* 商品详情只读。整件商品的动作在底栏，规格的动作在各自那一行，都只打开确认框 */}
      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current?.title.zh ?? ""}
        desc={current ? `${current.goodsNo} · ${current.merchantName}` : undefined}
        width="w-[560px]"
        footer={current && canAudit && current.status === "ON_SALE" ? (
          <Button variant="destructive" onClick={() => forceOffGoods(current)}>{c.btnForceOffGoods}</Button>
        ) : null}
      >
        {current && (
          <div>
            <DrawerSection first title={c.gaSectionInfo}>
              <FieldGrid>
                <Field className="mb-3" label={c.colStatus}><SkuStatusBadge value={current.status as Sku["status"]} /></Field>
                <Field className="mb-3" label={c.colCategory}>{current.categoryName ?? "—"}</Field>
              </FieldGrid>
              <Field className="mb-0" label={c.fieldI18nCopy}>
                <div className="space-y-1">
                  <div>zh：{current.title.zh}</div>
                  <div>en：{current.title.en ?? <span className="text-[var(--warning)]">{c.i18nFallbackLong}</span>}</div>
                  <div>ar：{current.title.ar ?? <span className="text-[var(--warning)]">{c.i18nFallbackLong}</span>}</div>
                </div>
              </Field>
            </DrawerSection>

            <DrawerSection title={c.fieldSkuList}>
              <div className="space-y-2">
                {current.skus.map((s) => (
                  <div key={s.skuNo} className="rounded-field border p-2">
                    <div className="flex items-center justify-between gap-2">
                      <span className="txt-caption text-muted-foreground">
                        {s.skuNo}{s.spec ? ` · ${s.spec}` : ""} · {c.colStock} {s.stock}
                      </span>
                      <span className="flex gap-1">
                        {MARKETS.map((m) => s.prices[m] === undefined
                          ? <Badge key={m} tone="danger">{fill(c.priceMissing, { m })}</Badge>
                          : <span key={m} className="tabular-nums text-muted-foreground">{m} {money(s.prices[m]!)}</span>)}
                      </span>
                    </div>
                    {canAudit && current.status === "PENDING" && (
                      <div className="mt-2 flex gap-2">
                        <Button size="sm" onClick={() => approveSku(current, s)}>{c.btnApprove}</Button>
                        <Button size="sm" variant="outline" onClick={() => rejectSku(current, s)}>{c.btnReject}</Button>
                      </div>
                    )}
                    {canAudit && current.status === "ON_SALE" && (
                      <div className="mt-2">
                        <Button size="sm" variant="outline" onClick={() => forceOffSku(current, s)}>{c.btnForceOff}</Button>
                      </div>
                    )}
                  </div>
                ))}
              </div>
            </DrawerSection>
          </div>
        )}
      </Drawer>

      {dialog}
    </>
  );
}
