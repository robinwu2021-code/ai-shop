package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 商家商品列表的页签筛选（读门店交易库生成的 Mapper）。判据与端上的 stateOf 同一套：
 * 按店管理（有门店上下架行）的看本店那一行，没按店管理的跟随主体级 on_sale；审核态三个页签不按店。
 */
@Component
public class MerchantGoodsFilters {

    static final String APPROVED = "APPROVED";
    static final String AUDITING = "AUDITING";
    static final String REJECTED = "REJECTED";
    static final String DRAFT = "DRAFT";
    static final String OUT_OF_STOCK = "OUT_OF_STOCK";
    private static final String STORE_LEVEL = "";

    private final CatalogItemMapper catalogItems;
    private final GoodsMapper goods;
    private final GoodsSkuStock stock;

    public MerchantGoodsFilters(CatalogItemMapper catalogItems, GoodsMapper goods, GoodsSkuStock stock) {
        this.catalogItems = catalogItems;
        this.goods = goods;
        this.stock = stock;
    }

    /** 本店在售 / 本店已下架（只看已过审的）：按店管理的看本店行，其余跟随主体级 */
    public void storeScopedSale(LambdaQueryWrapper<PrdGoods> w, String merchantNo, String storeNo, boolean wantOnSale) {
        List<PrdCatalogItem> rows = storeRowsOfEntity(merchantNo);
        Set<String> managed = goodsNos(rows, r -> true);
        Set<String> onHere = goodsNos(rows, r -> storeNo.equals(r.getStoreNo()) && on(r));
        w.eq(PrdGoods::getAuditStatus, APPROVED);
        if (managed.isEmpty()) {
            w.eq(PrdGoods::getOnSale, wantOnSale ? 1 : 0);
            return;
        }
        Set<String> hit = wantOnSale ? onHere
                : managed.stream().filter(no -> !onHere.contains(no)).collect(Collectors.toSet());
        w.and(q -> q.in(!hit.isEmpty(), PrdGoods::getGoodsNo, hit)
                .or(x -> x.notIn(PrdGoods::getGoodsNo, managed).eq(PrdGoods::getOnSale, wantOnSale ? 1 : 0)));
    }

    /** 「全部」页签也按店：排除已过审且本店未上架的那批；审核态的不受影响（正是等店主动手的那批） */
    public void excludeOffSaleHere(LambdaQueryWrapper<PrdGoods> w, String merchantNo, String storeNo) {
        if (blank(merchantNo) || blank(storeNo)) {
            return;
        }
        List<PrdCatalogItem> rows = storeRowsOfEntity(merchantNo);
        Set<String> offHere = goodsNos(rows, r -> true);
        offHere.removeAll(goodsNos(rows, r -> storeNo.equals(r.getStoreNo()) && on(r)));
        if (!offHere.isEmpty()) {
            w.and(q -> q.ne(PrdGoods::getAuditStatus, APPROVED).or(x -> x.notIn(PrdGoods::getGoodsNo, offHere)));
        }
    }

    /** 主体级状态页签（审核态与未按店时的在售/下架） */
    public void status(LambdaQueryWrapper<PrdGoods> w, String status) {
        switch (status == null ? "" : status) {
            case "ON_SALE" -> w.eq(PrdGoods::getOnSale, 1);
            case "OFF_SALE" -> w.eq(PrdGoods::getOnSale, 0).eq(PrdGoods::getAuditStatus, APPROVED);
            case "PENDING", AUDITING -> w.eq(PrdGoods::getAuditStatus, AUDITING);
            case REJECTED -> w.eq(PrdGoods::getAuditStatus, REJECTED);
            case DRAFT -> w.eq(PrdGoods::getAuditStatus, DRAFT);
            default -> { }
        }
    }

    /** 缺货：所有 SKU 的默认可售量都为 0 的商品（库存在 SKU 上，落不到 prd_goods 的列上） */
    public List<String> outOfStockGoodsNos(String merchantNo) {
        if (blank(merchantNo)) {
            return List.of();
        }
        List<PrdSku> skus = stock.homeSkusOfEntity(merchantNo);
        if (skus.isEmpty()) {
            return List.of();
        }
        Map<String, PrdGoods> owners = DataScopeContext.executeWithoutScope(() -> goods.selectList(
                        Wrappers.<PrdGoods>lambdaQuery().eq(PrdGoods::getEntityNo, merchantNo)))
                .stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, Function.identity(), (a, b) -> a));
        Map<String, Integer> available = stock.defaultAvailable(owners, skus);
        Map<String, Boolean> anyInStock = new LinkedHashMap<>();
        for (PrdSku s : skus) {
            anyInStock.merge(s.getGoodsNo(), available.getOrDefault(s.getSkuNo(), 0) > 0, (a, b) -> a || b);
        }
        return anyInStock.entrySet().stream().filter(e -> !e.getValue()).map(Map.Entry::getKey).toList();
    }

    /** 一批商品的门店上下架行（门店层，不含餐饮菜单条目） */
    public List<PrdCatalogItem> storeRows(List<String> goodsNos) {
        return DataScopeContext.executeWithoutScope(() -> catalogItems.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).in(PrdCatalogItem::getGoodsNo, goodsNos)));
    }

    static boolean on(PrdCatalogItem r) {
        return Integer.valueOf(1).equals(r.getEnabled());
    }

    private List<PrdCatalogItem> storeRowsOfEntity(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() -> catalogItems.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).eq(PrdCatalogItem::getEntityNo, merchantNo)));
    }

    private static Set<String> goodsNos(List<PrdCatalogItem> rows, java.util.function.Predicate<PrdCatalogItem> p) {
        return rows.stream().filter(p).map(PrdCatalogItem::getGoodsNo).collect(Collectors.toSet());
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
