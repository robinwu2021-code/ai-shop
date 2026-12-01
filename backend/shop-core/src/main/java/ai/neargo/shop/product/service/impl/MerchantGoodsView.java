package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import ai.neargo.shop.store.entity.PrdServiceDefinition;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.CatalogItemMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsRevisionMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.ServiceDefinitionMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 商家视角：在基础详情上叠门店价、本店库存、各市场价与成本条码、审核与本店上下架状态、草稿、服务时长归属
 * （与旧 {@code MerchantGoodsServiceImpl#merchantView} 同一套口径，读门店交易库生成的 Mapper）。
 */
@Component
public class MerchantGoodsView {

    /** 商品修订里仍算「草稿」的两个状态 */
    static final List<String> DRAFT_STATES = List.of("EDITING", "SUBMITTED");
    /** 门店上下架行：catalog_version_no 为空串的那一层（餐饮菜单条目不在这一层） */
    private static final String STORE_LEVEL = "";

    private final GoodsSkuStock stock;
    private final GoodsDetailAssembler assembler;
    private final CatalogItemMapper catalogItems;
    private final GoodsRevisionMapper revisions;
    private final ServiceDefinitionMapper serviceDefinitions;

    public MerchantGoodsView(GoodsSkuStock stock, GoodsDetailAssembler assembler, CatalogItemMapper catalogItems,
                             GoodsRevisionMapper revisions, ServiceDefinitionMapper serviceDefinitions) {
        this.stock = stock;
        this.assembler = assembler;
        this.catalogItems = catalogItems;
        this.revisions = revisions;
        this.serviceDefinitions = serviceDefinitions;
    }

    /** storeNo：当前门店（可空）；storeOnSale：列表行带的本店在售标记，单件详情传 null */
    public GoodsVO of(PrdGoods g, GoodsVO base, String storeNo, Boolean storeOnSale) {
        return new GoodsVO(base.goodsNo(), base.title(), base.subtitle(), base.cover(), base.images(), base.detail(),
                base.detailImages(), base.type(), base.categoryNo(), base.merchant(), base.rating(), base.ratingCount(),
                base.price(), base.originPrice(), base.fulfillments(), base.specGroups(),
                withMarketPrices(g.getGoodsNo(), storeSkus(base.skus(), storeNo)), base.sales(), base.cutoffAt(),
                base.arrivalDesc(), base.weighed(), base.origin(), base.durationMin(), base.storeName(),
                base.limitPerUser(), base.onSale(), status(g, storeNo),
                // 译文原文只在商家侧下发：编辑页保存是整份覆盖，拿不到原文会清空别的语言
                assembler.stringMap(g.getTitleI18n()), assembler.stringMap(g.getSubtitleI18n()), g.getStdNo(),
                g.getAuditReason(), GoodsDetailAssembler.groupBuyConf(g), assembler.params(g.getParams()),
                draft(g.getGoodsNo()) != null, storeOnSale, null, base.saleMode(), null, null, null, null,
                base.restrictedRegions())
                .withFreightTemplateNo(g.getFreightTemplateNo())
                .withDurationByDefinition("SERVICE".equals(g.getType()) && durationOwnedByDefinition(g) ? Boolean.TRUE : null);
    }

    /** 最新一版仍在编辑或已提交待审的修订；没有返回 null */
    public PrdGoodsRevision draft(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> revisions.selectOne(Wrappers.<PrdGoodsRevision>lambdaQuery()
                .eq(PrdGoodsRevision::getGoodsNo, goodsNo).in(PrdGoodsRevision::getStatus, DRAFT_STATES)
                .orderByDesc(PrdGoodsRevision::getRevisionNo).last("limit 1")));
    }

    /** 审核态优先；过审后按本店上下架 */
    private String status(PrdGoods g, String storeNo) {
        return switch (g.getAuditStatus() == null ? "" : g.getAuditStatus()) {
            case "DRAFT" -> "DRAFT";
            case "AUDITING" -> "PENDING";
            case "REJECTED" -> "REJECTED";
            default -> storeOnSale(g, storeNo) ? "ON_SALE" : "OFF_SALE";
        };
    }

    /** 按店管理的看本店那一行，没有门店行或没有当前门店时跟随主体级 */
    private boolean storeOnSale(PrdGoods g, String storeNo) {
        boolean entityOn = Integer.valueOf(1).equals(g.getOnSale());
        List<PrdCatalogItem> rows = DataScopeContext.executeWithoutScope(() -> catalogItems.selectList(
                Wrappers.<PrdCatalogItem>lambdaQuery().eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL)
                        .eq(PrdCatalogItem::getGoodsNo, g.getGoodsNo())));
        if (rows.isEmpty() || storeNo == null || storeNo.isBlank()) {
            return entityOn;
        }
        return entityOn && rows.stream().anyMatch(r -> storeNo.equals(r.getStoreNo()) && Integer.valueOf(1).equals(r.getEnabled()));
    }

    /** 门店价换成当前门店的；按店管理库存的 SKU，库存换成本店那一行（没有行记 0） */
    private List<GoodsVO.SkuVO> storeSkus(List<GoodsVO.SkuVO> skus, String storeNo) {
        if (storeNo == null || storeNo.isBlank() || skus == null || skus.isEmpty()) {
            return skus;
        }
        List<String> skuNos = skus.stream().map(GoodsVO.SkuVO::skuNo).toList();
        Map<String, Long> prices = stock.storePrices(storeNo, skuNos);
        Map<String, PrdStoreSku> byStore = stock.perStoreRows(skuNos);
        Set<String> perStore = byStore.values().stream().map(PrdStoreSku::getSkuNo).collect(Collectors.toSet());
        return skus.stream().map(s -> new GoodsVO.SkuVO(s.skuNo(), s.optionValues(), s.spec(), s.price(), s.originPrice(),
                perStore.contains(s.skuNo()) ? GoodsSkuStock.available(byStore.get(s.skuNo() + "@" + storeNo)) : s.stock(),
                s.nominalGram(), s.priceByMarket(), prices.containsKey(s.skuNo()) ? prices.get(s.skuNo()) : s.storePrice(),
                s.costPrice(), s.barcode(), s.merchantSkuCode(), s.saleUnit())).toList();
    }

    /** 商家侧回显：各市场价、成本价、条码、商家编码（取全部市场的 SKU 行） */
    private List<GoodsVO.SkuVO> withMarketPrices(String goodsNo, List<GoodsVO.SkuVO> skus) {
        if (skus == null || skus.isEmpty()) {
            return skus;
        }
        List<PrdSku> rows = stock.allMarketSkus(goodsNo);
        Map<String, Map<String, Long>> bySku = rows.stream().filter(r -> r.getPrice() != null).collect(Collectors.groupingBy(
                PrdSku::getSkuNo, Collectors.toMap(PrdSku::getMarket, PrdSku::getPrice, (a, b) -> a)));
        Map<String, Long> cost = first(rows, PrdSku::getCostPrice);
        Map<String, String> barcode = first(rows, PrdSku::getBarcode);
        Map<String, String> code = first(rows, PrdSku::getMerchantSkuCode);
        return skus.stream().map(s -> new GoodsVO.SkuVO(s.skuNo(), s.optionValues(), s.spec(), s.price(), s.originPrice(),
                s.stock(), s.nominalGram(), bySku.getOrDefault(s.skuNo(), Map.of()), s.storePrice(), cost.get(s.skuNo()),
                barcode.get(s.skuNo()), code.get(s.skuNo()), s.saleUnit())).toList();
    }

    private static <T> Map<String, T> first(List<PrdSku> rows, java.util.function.Function<PrdSku, T> f) {
        return rows.stream().filter(r -> f.apply(r) != null)
                .collect(Collectors.toMap(PrdSku::getSkuNo, f, (a, b) -> a));
    }

    private boolean durationOwnedByDefinition(PrdGoods g) {
        return g.getGoodsNo() != null && DataScopeContext.executeWithoutScope(() -> serviceDefinitions.selectCount(
                Wrappers.<PrdServiceDefinition>lambdaQuery().eq(PrdServiceDefinition::getGoodsNo, g.getGoodsNo()))) > 0;
    }
}
