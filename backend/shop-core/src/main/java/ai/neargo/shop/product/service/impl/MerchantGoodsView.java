package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.assembler.GoodsDetailAssembler;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.product.policy.GoodsViewStatuses;
import ai.neargo.shop.product.policy.RevisionStates;
import ai.neargo.shop.product.service.SkuIdentityService.BarcodeVO;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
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
 * 商家视角：在基础详情上叠门店价、本店库存、临时停售与限量、在用条码、各市场价与成本条码、审核与本店上下架状态、草稿、服务时长归属
 * （与旧 {@code MerchantGoodsServiceImpl#merchantView} 同一套口径，读门店交易库生成的 Mapper）。
 */
@Component
public class MerchantGoodsView {

    /** 门店上下架行：catalog_version_no 为空串的那一层（餐饮菜单条目不在这一层） */
    private static final String STORE_LEVEL = "";

    private final GoodsSkuStock stock;
    private final GoodsDetailAssembler assembler;
    private final CatalogItemMapper catalogItems;
    private final GoodsRevisionMapper revisions;
    private final ServiceDefinitionMapper serviceDefinitions;
    private final SaleRestrictionPort restrictions;
    private final SkuBarcodeBook barcodes;

    public MerchantGoodsView(GoodsSkuStock stock, GoodsDetailAssembler assembler, CatalogItemMapper catalogItems,
                             GoodsRevisionMapper revisions, ServiceDefinitionMapper serviceDefinitions,
                             SaleRestrictionPort restrictions, SkuBarcodeBook barcodes) {
        this.stock = stock;
        this.assembler = assembler;
        this.catalogItems = catalogItems;
        this.revisions = revisions;
        this.serviceDefinitions = serviceDefinitions;
        this.restrictions = restrictions;
        this.barcodes = barcodes;
    }

    /** 单件详情：一件商品的整页批量 */
    public GoodsVO of(PrdGoods g, GoodsVO base, String storeNo, List<PrdSku> allMarkets) {
        return ofAll(List.of(g), Map.of(g.getGoodsNo(), base), storeNo, false, allMarkets).get(0);
    }

    /**
     * 整页批量：门店价、各店库存、全市场 SKU、门店上下架行、草稿、服务定义各查一次。
     * listRows：列表行要带「本店在售」标记（有门店行的商品才带）；详情不带。
     * allMarkets：调用方已取的这批商品全市场 SKU 行（基础组装要从里面挑本国市场），传 null 则这里查。
     */
    public List<GoodsVO> ofAll(List<PrdGoods> rows, Map<String, GoodsVO> bases, String storeNo, boolean listRows,
                               List<PrdSku> allMarkets) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Overlay o = load(rows, bases, storeNo, allMarkets);
        return rows.stream().map(g -> one(g, bases.get(g.getGoodsNo()), storeNo, listRows, o)).toList();
    }

    private GoodsVO one(PrdGoods g, GoodsVO base, String storeNo, boolean listRows, Overlay o) {
        List<PrdCatalogItem> here = o.storeRows().getOrDefault(g.getGoodsNo(), List.of());
        Boolean storeOnSale = listRows && !blank(storeNo) && !here.isEmpty() ? onHere(here, storeNo) : null;
        return new GoodsVO(base.goodsNo(), base.title(), base.subtitle(), base.cover(), base.images(), base.detail(),
                base.detailImages(), base.type(), base.categoryNo(), base.merchant(), base.rating(), base.ratingCount(),
                base.price(), base.originPrice(), base.fulfillments(), base.specGroups(),
                withMarketPrices(o.marketSkus().getOrDefault(g.getGoodsNo(), List.of()), storeSkus(base.skus(), storeNo, o)),
                base.sales(), base.cutoffAt(), base.arrivalDesc(), base.weighed(), base.origin(), base.durationMin(),
                base.storeName(), base.limitPerUser(), base.onSale(), status(g, storeNo, here),
                // 译文原文只在商家侧下发：编辑页保存是整份覆盖，拿不到原文会清空别的语言
                assembler.stringMap(g.getTitleI18n()), assembler.stringMap(g.getSubtitleI18n()), g.getStdNo(),
                g.getAuditReason(), GoodsDetailAssembler.groupBuyConf(g), assembler.params(g.getParams()),
                o.drafted().contains(g.getGoodsNo()), storeOnSale, null, base.saleMode(), null, null, null, null,
                base.restrictedRegions())
                .withFreightTemplateNo(g.getFreightTemplateNo())
                .withPlatformSuspended(Integer.valueOf(1).equals(g.getPlatformSuspended()))
                .withDurationByDefinition(o.definitionOwned().contains(g.getGoodsNo()) ? Boolean.TRUE : null);
    }

    /** 一页的叠加数据 */
    private record Overlay(Map<String, Long> storePrices, Map<String, PrdStoreSku> perStore,
                           Map<String, SaleRestrictionPort.State> restricted, Map<String, List<BarcodeVO>> barcodes,
                           Map<String, List<PrdSku>> marketSkus, Map<String, List<PrdCatalogItem>> storeRows,
                           Set<String> drafted, Set<String> definitionOwned) {
    }

    private Overlay load(List<PrdGoods> rows, Map<String, GoodsVO> bases, String storeNo, List<PrdSku> allMarkets) {
        List<String> goodsNos = rows.stream().map(PrdGoods::getGoodsNo).distinct().toList();
        List<String> skuNos = bases.values().stream().filter(b -> b.skus() != null)
                .flatMap(b -> b.skus().stream()).map(GoodsVO.SkuVO::skuNo).distinct().toList();
        boolean here = !blank(storeNo) && !skuNos.isEmpty();
        List<String> services = rows.stream().filter(g -> "SERVICE".equals(g.getType())).map(PrdGoods::getGoodsNo).toList();
        return new Overlay(
                here ? stock.storePrices(storeNo, skuNos) : Map.of(),
                here ? stock.perStoreRows(skuNos) : Map.of(),
                here ? restrictions.states(storeNo, skuNos) : Map.of(),
                here ? barcodes.active(skuNos) : Map.of(),
                skuNos.isEmpty() ? Map.of() : (allMarkets != null ? allMarkets : stock.allMarketSkus(goodsNos)).stream()
                        .collect(Collectors.groupingBy(PrdSku::getGoodsNo)),
                blank(storeNo) ? Map.of() : scoped(() -> catalogItems.selectList(Wrappers.<PrdCatalogItem>lambdaQuery()
                        .eq(PrdCatalogItem::getCatalogVersionNo, STORE_LEVEL).in(PrdCatalogItem::getGoodsNo, goodsNos)))
                        .stream().collect(Collectors.groupingBy(PrdCatalogItem::getGoodsNo)),
                scoped(() -> revisions.selectList(Wrappers.<PrdGoodsRevision>lambdaQuery()
                        .in(PrdGoodsRevision::getGoodsNo, goodsNos)
                        .in(PrdGoodsRevision::getStatus, RevisionStates.DRAFT_STATES)))
                        .stream().map(PrdGoodsRevision::getGoodsNo).collect(Collectors.toSet()),
                services.isEmpty() ? Set.of() : scoped(() -> serviceDefinitions.selectList(
                        Wrappers.<PrdServiceDefinition>lambdaQuery()
                                .in(PrdServiceDefinition::getGoodsNo, services)))
                        .stream().map(PrdServiceDefinition::getGoodsNo).collect(Collectors.toSet()));
    }

    /** 最新一版仍在编辑或已提交待审的修订；没有返回 null */
    public PrdGoodsRevision draft(String goodsNo) {
        return scoped(() -> revisions.selectOne(Wrappers.<PrdGoodsRevision>lambdaQuery()
                .eq(PrdGoodsRevision::getGoodsNo, goodsNo).in(PrdGoodsRevision::getStatus, RevisionStates.DRAFT_STATES)
                .orderByDesc(PrdGoodsRevision::getRevisionNo).last("limit 1")));
    }

    /** 审核态优先；过审后按本店上下架：有门店行且有当前门店时看本店那一行，否则跟随主体级 */
    private static String status(PrdGoods g, String storeNo, List<PrdCatalogItem> here) {
        return switch (g.getAuditStatus() == null ? "" : g.getAuditStatus()) {
            case GoodsKinds.DRAFT -> GoodsViewStatuses.DRAFT;
            case GoodsKinds.AUDITING -> GoodsViewStatuses.PENDING;
            case GoodsKinds.REJECTED -> GoodsViewStatuses.REJECTED;
            default -> Integer.valueOf(1).equals(g.getOnSale()) && (here.isEmpty() || blank(storeNo) || onHere(here, storeNo))
                    ? GoodsViewStatuses.ON_SALE : GoodsViewStatuses.OFF_SALE;
        };
    }

    private static boolean onHere(List<PrdCatalogItem> here, String storeNo) {
        return here.stream().anyMatch(r -> storeNo.equals(r.getStoreNo()) && Integer.valueOf(1).equals(r.getEnabled()));
    }

    /** 门店价换成当前门店的；按店管理库存的 SKU，库存换成本店那一行（没有行记 0）；带上本店的停售与限量、在用条码 */
    private static List<GoodsVO.SkuVO> storeSkus(List<GoodsVO.SkuVO> skus, String storeNo, Overlay o) {
        if (blank(storeNo) || skus == null || skus.isEmpty()) {
            return skus;
        }
        Set<String> perStore = o.perStore().values().stream().map(PrdStoreSku::getSkuNo).collect(Collectors.toSet());
        return skus.stream().map(s -> withCounterFacts(o, new GoodsVO.SkuVO(s.skuNo(),
                s.optionValues(), s.spec(), s.price(), s.originPrice(),
                perStore.contains(s.skuNo()) ? GoodsSkuStock.available(o.perStore().get(s.skuNo() + "@" + storeNo)) : s.stock(),
                s.nominalGram(), s.priceByMarket(), o.storePrices().getOrDefault(s.skuNo(), s.storePrice()),
                s.costPrice(), s.barcode(), s.merchantSkuCode(), s.saleUnit()))).toList();
    }

    private static GoodsVO.SkuVO withCounterFacts(Overlay o, GoodsVO.SkuVO s) {
        SaleRestrictionPort.State state = o.restricted().get(s.skuNo());
        return new GoodsVO.SkuVO(s.skuNo(), s.optionValues(), s.spec(), s.price(), s.originPrice(), s.stock(),
                s.nominalGram(), s.priceByMarket(), s.storePrice(), s.costPrice(), s.barcode(), s.merchantSkuCode(),
                s.saleUnit(), state != null && state.paused(), state == null ? null : state.left(),
                o.barcodes().getOrDefault(s.skuNo(), List.of()));
    }

    /** 商家侧回显：各市场价、成本价、条码、商家编码（取全部市场的 SKU 行） */
    private static List<GoodsVO.SkuVO> withMarketPrices(List<PrdSku> rows, List<GoodsVO.SkuVO> skus) {
        if (skus == null || skus.isEmpty()) {
            return skus;
        }
        Map<String, Map<String, Long>> bySku = rows.stream().filter(r -> r.getPrice() != null).collect(Collectors.groupingBy(
                PrdSku::getSkuNo, Collectors.toMap(PrdSku::getMarket, PrdSku::getPrice, (a, b) -> a)));
        Map<String, Long> cost = first(rows, PrdSku::getCostPrice);
        Map<String, String> barcode = first(rows, PrdSku::getBarcode);
        Map<String, String> code = first(rows, PrdSku::getMerchantSkuCode);
        return skus.stream().map(s -> new GoodsVO.SkuVO(s.skuNo(), s.optionValues(), s.spec(), s.price(), s.originPrice(),
                s.stock(), s.nominalGram(), bySku.getOrDefault(s.skuNo(), Map.of()), s.storePrice(), cost.get(s.skuNo()),
                barcode.get(s.skuNo()), code.get(s.skuNo()), s.saleUnit(), s.salePaused(), s.saleLimitLeft(), s.barcodes())).toList();
    }

    private static <T> Map<String, T> first(List<PrdSku> rows, java.util.function.Function<PrdSku, T> f) {
        return rows.stream().filter(r -> f.apply(r) != null)
                .collect(Collectors.toMap(PrdSku::getSkuNo, f, (a, b) -> a));
    }

    private static <T> T scoped(java.util.function.Supplier<T> q) {
        return DataScopeContext.executeWithoutScope(q);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
