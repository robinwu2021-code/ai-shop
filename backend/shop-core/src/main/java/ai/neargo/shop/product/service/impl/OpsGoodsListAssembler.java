package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.OpsCategoryVO;
import ai.neargo.shop.product.dto.OpsGoodsListVO;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.product.policy.GoodsViewStatuses;
import ai.neargo.shop.product.service.CategoryService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 运营端商品列表的一页行：SKU（按 SKU 号合并各市场价）、默认库存、商户名、类目名；指定门店时带本店在售与本店库存。 */
@Component
public class OpsGoodsListAssembler {

    private record StoreProjection(Set<String> managedGoods, Set<String> onHere, Set<String> managedSkus,
                                   Map<String, Integer> stockHere) {
    }

    private final GoodsSkuStock stock;
    private final StoreShelfRows shelf;
    private final StoreSkuMapper storeSkus;
    private final MerchantQueryPort merchants;
    private final CategoryService categories;
    private final GoodsDetailAssembler assembler;

    public OpsGoodsListAssembler(GoodsSkuStock stock, StoreShelfRows shelf, StoreSkuMapper storeSkus,
                                 MerchantQueryPort merchants, CategoryService categories, GoodsDetailAssembler assembler) {
        this.stock = stock;
        this.shelf = shelf;
        this.storeSkus = storeSkus;
        this.merchants = merchants;
        this.categories = categories;
        this.assembler = assembler;
    }

    public List<OpsGoodsListVO> rows(List<PrdGoods> page, String storeNo) {
        Map<String, PrdGoods> byNo = page.stream().collect(Collectors.toMap(PrdGoods::getGoodsNo, g -> g, (a, b) -> a,
                LinkedHashMap::new));
        List<PrdSku> skus = stock.allMarketSkus(byNo.keySet());
        Map<String, Integer> available = stock.defaultAvailable(byNo, skus);
        Map<String, List<PrdSku>> skusByGoods = skus.stream().collect(Collectors.groupingBy(PrdSku::getGoodsNo));
        var briefs = merchants.findAll(page.stream().map(PrdGoods::getEntityNo).collect(Collectors.toSet()));
        // 类目总量有限，一次取全表比按需查 N 次划算
        Map<String, String> categoryNames = categories.list(null, null, true).stream()
                .collect(Collectors.toMap(OpsCategoryVO::categoryNo, OpsCategoryVO::name, (a, b) -> a));
        StoreProjection proj = storeNo == null || storeNo.isBlank() ? null
                : project(storeNo, byNo.keySet(), skus.stream().map(PrdSku::getSkuNo).distinct().toList());
        return page.stream().map(g -> {
            var brief = briefs.get(g.getEntityNo());
            Map<String, String> titleI18n = assembler.stringMap(g.getTitleI18n());
            Boolean storeOnSale = proj == null || !proj.managedGoods().contains(g.getGoodsNo()) ? null
                    : proj.onHere().contains(g.getGoodsNo());
            return new OpsGoodsListVO(g.getGoodsNo(), new OpsGoodsListVO.TitleVO(g.getTitle(), titleI18n.get("en"),
                    titleI18n.get("ar")), g.getCover(), g.getEntityNo(),
                    brief == null ? g.getEntityNo() : brief.merchantName(), g.getCategoryNo(),
                    g.getCategoryNo() == null ? null : categoryNames.get(g.getCategoryNo()), status(g),
                    skuRows(skusByGoods.getOrDefault(g.getGoodsNo(), List.of()), available, proj), storeOnSale,
                    Integer.valueOf(1).equals(g.getPlatformSuspended()));
        }).toList();
    }

    private List<OpsGoodsListVO.OpsSkuVO> skuRows(List<PrdSku> rows, Map<String, Integer> available, StoreProjection proj) {
        Map<String, List<PrdSku>> bySku = rows.stream().collect(Collectors.groupingBy(PrdSku::getSkuNo, LinkedHashMap::new,
                Collectors.toList()));
        return bySku.values().stream().map(same -> {
            PrdSku any = same.get(0);
            Map<String, Long> prices = same.stream().filter(r -> r.getPrice() != null)
                    .collect(Collectors.toMap(PrdSku::getMarket, PrdSku::getPrice, (a, b) -> a));
            Integer storeStock = proj == null || !proj.managedSkus().contains(any.getSkuNo()) ? null
                    : proj.stockHere().getOrDefault(any.getSkuNo(), 0);
            return new OpsGoodsListVO.OpsSkuVO(any.getSkuNo(), assembler.strings(any.getOptionValues()), any.getSpec(),
                    prices, available.getOrDefault(any.getSkuNo(), 0), storeStock);
        }).toList();
    }

    private StoreProjection project(String storeNo, Set<String> goodsNos, List<String> skuNos) {
        List<PrdCatalogItem> goodsRows = shelf.rowsOf(goodsNos);
        List<PrdStoreSku> stockRows = skuNos.isEmpty() ? List.of() : DataScopeContext.executeWithoutScope(() ->
                storeSkus.selectList(Wrappers.<PrdStoreSku>lambdaQuery().in(PrdStoreSku::getSkuNo, skuNos)
                        .ne(PrdStoreSku::getStoreNo, "").isNotNull(PrdStoreSku::getSellableQty)));
        return new StoreProjection(
                goodsRows.stream().map(PrdCatalogItem::getGoodsNo).collect(Collectors.toSet()),
                goodsRows.stream().filter(r -> storeNo.equals(r.getStoreNo()) && Integer.valueOf(1).equals(r.getEnabled()))
                        .map(PrdCatalogItem::getGoodsNo).collect(Collectors.toSet()),
                stockRows.stream().map(PrdStoreSku::getSkuNo).collect(Collectors.toSet()),
                stockRows.stream().filter(r -> storeNo.equals(r.getStoreNo()))
                        .collect(Collectors.toMap(PrdStoreSku::getSkuNo, GoodsSkuStock::available, (a, b) -> a)));
    }

    /** 草稿对运营原样下发：他要能一眼认出「这不是等我审的」 */
    private static String status(PrdGoods g) {
        String audit = g.getAuditStatus() == null ? "" : g.getAuditStatus();
        return switch (audit) {
            case GoodsKinds.DRAFT, GoodsKinds.AUDITING, GoodsKinds.REJECTED -> audit;
            default -> Integer.valueOf(1).equals(g.getOnSale())
                    ? GoodsViewStatuses.ON_SALE : GoodsViewStatuses.OFF_SALE;
        };
    }
}
