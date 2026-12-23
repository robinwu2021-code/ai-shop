package ai.neargo.shop.product.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.mapper.SkuBarcodeSqlMapper.Holder;
import ai.neargo.shop.product.policy.GoodsViewStatuses;
import ai.neargo.shop.product.service.SkuListPrices;
import ai.neargo.shop.product.service.impl.GoodsDetailReader;
import ai.neargo.shop.product.service.impl.SkuBarcodeBook;
import ai.neargo.shop.spi.product.SkuCodeLookupPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** 按码找商品：先认码，再用商家商品列表同一套读法取本店的售价、库存与在售状态。 */
@Component
public class SkuCodeLookupPortImpl implements SkuCodeLookupPort {

    private static final String TENANT = "MAIN";

    private final SkuBarcodeBook barcodes;
    private final SkuMapper skus;
    private final GoodsMapper goods;
    private final GoodsDetailReader reader;
    private final SkuListPrices listPrices;

    public SkuCodeLookupPortImpl(SkuBarcodeBook barcodes, SkuMapper skus, GoodsMapper goods, GoodsDetailReader reader,
            SkuListPrices listPrices) {
        this.barcodes = barcodes;
        this.skus = skus;
        this.goods = goods;
        this.reader = reader;
        this.listPrices = listPrices;
    }

    /** 码认到了哪个 SKU、按什么认的；holder 只有条码命中才有 */
    private record Hit(CodeKind kind, String goodsNo, Holder holder) {
    }

    @Override
    public Lookup find(String entityNo, String storeNo, String code) {
        String wanted = code.trim();
        Map<String, Hit> hits = hits(entityNo, wanted);
        if (hits.isEmpty()) {
            return new Lookup(wanted, Result.NOT_FOUND, List.of());
        }
        Map<String, GoodsVO> here = goodsHere(entityNo, storeNo, hits);
        Map<String, Long> catalogPrices = listPrices.catalogPrices(storeNo, hits.keySet());
        List<Item> all = hits.entrySet().stream().flatMap(e -> item(e.getKey(), e.getValue(), here, catalogPrices)).toList();
        List<Item> selling = all.stream().filter(Item::onSale).toList();
        if (selling.isEmpty()) {
            return new Lookup(wanted, Result.NOT_SOLD_HERE, all);
        }
        return new Lookup(wanted, selling.size() == 1 ? Result.FOUND : Result.MULTIPLE, selling);
    }

    /** SKU 号 → 命中。同一个 SKU 被几种方式命中只留第一种：条码、货号、SKU 编号 */
    private Map<String, Hit> hits(String entityNo, String code) {
        Map<String, Hit> out = new LinkedHashMap<>();
        barcodes.holders(entityNo, List.of(code))
                .forEach(h -> out.putIfAbsent(h.skuNo(), new Hit(CodeKind.BARCODE, h.goodsNo(), h)));
        rows(entityNo, PrdSku::getMerchantSkuCode, code)
                .forEach(s -> out.putIfAbsent(s.getSkuNo(), new Hit(CodeKind.ITEM_CODE, s.getGoodsNo(), null)));
        rows(entityNo, PrdSku::getSkuNo, code)
                .forEach(s -> out.putIfAbsent(s.getSkuNo(), new Hit(CodeKind.SKU_NO, s.getGoodsNo(), null)));
        return out;
    }

    private List<PrdSku> rows(String entityNo, SFunction<PrdSku, String> column, String value) {
        return DataScopeContext.executeWithoutScope(() -> skus.selectList(Wrappers.<PrdSku>lambdaQuery()
                .eq(PrdSku::getTenantNo, TENANT).eq(PrdSku::getEntityNo, entityNo).eq(column, value)));
    }

    /** 命中的商品里属于本店的；没有归属门店的每家店都算 */
    private Map<String, GoodsVO> goodsHere(String entityNo, String storeNo, Map<String, Hit> hits) {
        List<String> goodsNos = hits.values().stream().map(Hit::goodsNo).distinct().toList();
        List<PrdGoods> rows = DataScopeContext.executeWithoutScope(() -> goods.selectList(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getEntityNo, entityNo).in(PrdGoods::getGoodsNo, goodsNos)
                .and(x -> x.eq(PrdGoods::getStoreNo, storeNo).or().isNull(PrdGoods::getStoreNo))));
        return reader.readAll(rows, storeNo, true).stream().collect(Collectors.toMap(GoodsVO::goodsNo, Function.identity()));
    }

    private static Stream<Item> item(String skuNo, Hit hit, Map<String, GoodsVO> here,
            Map<String, Long> catalogPrices) {
        GoodsVO g = here.get(hit.goodsNo());
        if (g == null) {
            return Stream.empty();
        }
        Holder h = hit.holder();
        return g.skus().stream().filter(s -> skuNo.equals(s.skuNo())).map(s -> new Item(hit.kind(),
                h == null ? null : h.barcodeType(), h == null ? null : h.packLevel(),
                h == null ? BigDecimal.ONE : h.packQty(), h == null ? null : Integer.valueOf(1).equals(h.isPrimary()),
                skuNo, g.goodsNo(), g.title(), g.cover(), g.type(), s.optionValues(), s.saleUnit(), g.weighed(),
                SkuListPrices.pick(catalogPrices.get(skuNo), s.storePrice(), s.price()).orZero(), s.stock(),
                GoodsViewStatuses.ON_SALE.equals(g.status()), g.status(),
                Boolean.TRUE.equals(s.salePaused()), s.saleLimitLeft()));
    }
}
