package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.service.MerchantGoodsService.GoodsBrief;
import ai.neargo.shop.product.service.MerchantShelfQueryService;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class MerchantShelfQueryServiceImpl implements MerchantShelfQueryService {

    /** 门店上下架那一层（餐饮菜单条目不在这一层） */
    private static final String STORE_LEVEL = "";
    private static final String ENTITY_POOL = "";
    /** 商家可配的四路；服务类两路是商品属性，不受店铺开关影响 */
    private static final Set<String> CONFIGURABLE = Set.of(Fulfillments.STORE_PICKUP, Fulfillments.NEIGHBOR_PICKUP,
            Fulfillments.MERCHANT_DELIVERY, Fulfillments.EXPRESS);

    private final GoodsMapper goods;
    private final CatalogItemMapper catalogItems;
    private final StoreSkuMapper storeSkus;
    private final GoodsDetailAssembler assembler;

    public MerchantShelfQueryServiceImpl(GoodsMapper goods, CatalogItemMapper catalogItems, StoreSkuMapper storeSkus,
                                         GoodsDetailAssembler assembler) {
        this.goods = goods;
        this.catalogItems = catalogItems;
        this.storeSkus = storeSkus;
        this.assembler = assembler;
    }

    @Override
    public List<GoodsBrief> onlyFulfillment(String merchantNo, String storeNo, String channel) {
        if (merchantNo == null || channel == null || channel.isBlank()) {
            return List.of();
        }
        List<PrdGoods> rows = DataScopeContext.executeWithoutScope(() -> goods.selectList(Wrappers.<PrdGoods>lambdaQuery()
                .select(PrdGoods::getGoodsNo, PrdGoods::getTitle, PrdGoods::getFulfillments)
                .eq(PrdGoods::getEntityNo, merchantNo).eq(PrdGoods::getOnSale, 1).orderByDesc(PrdGoods::getId)));
        if (rows.isEmpty()) {
            return List.of();
        }
        // 有本店行且下架的不算：那件货在这家店本来就没卖
        Set<String> offHere = storeNo == null || storeNo.isBlank() ? Set.of()
                : DataScopeContext.executeWithoutScope(() -> catalogItems.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                        .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).eq(PrdCatalogItem::getStoreNo, storeNo)
                        .eq(PrdCatalogItem::getEnabled, 0)))
                .stream().map(PrdCatalogItem::getGoodsNo).collect(Collectors.toSet());
        List<GoodsBrief> out = new ArrayList<>();
        for (PrdGoods g : rows) {
            List<String> ways = assembler.strings(g.getFulfillments()).stream().filter(CONFIGURABLE::contains).toList();
            if (!offHere.contains(g.getGoodsNo()) && ways.size() == 1 && ways.get(0).equals(channel)) {
                out.add(new GoodsBrief(g.getGoodsNo(), g.getTitle()));
            }
        }
        return out;
    }

    @Override
    public Map<String, Integer> outOfStockCountByStore(String merchantNo, Collection<String> storeNos) {
        // 空集合 = 一家都不看（fail-closed）：当成不过滤的话，没被授权到任何门店的店员会看到全主体的缺货
        if (merchantNo == null || merchantNo.isBlank() || (storeNos != null && storeNos.isEmpty())) {
            return Map.of();
        }
        List<PrdStoreSku> rows = DataScopeContext.executeWithoutScope(() -> storeSkus.selectList(
                Wrappers.<PrdStoreSku>lambdaQuery().eq(PrdStoreSku::getEntityNo, merchantNo)
                        .ne(PrdStoreSku::getStoreNo, ENTITY_POOL).isNotNull(PrdStoreSku::getSellableQty)
                        .in(storeNos != null, PrdStoreSku::getStoreNo, storeNos == null ? List.of() : storeNos)));
        Map<String, Integer> out = new LinkedHashMap<>();
        for (PrdStoreSku r : rows) {
            // 可售 = 库存 − 锁定：20 件全被未付款的单锁着，货架上就是空的
            if (r.getStoreNo() != null && !r.getStoreNo().isBlank() && GoodsSkuStock.available(r) <= 0) {
                out.merge(r.getStoreNo(), 1, Integer::sum);
            }
        }
        return out;
    }
}
