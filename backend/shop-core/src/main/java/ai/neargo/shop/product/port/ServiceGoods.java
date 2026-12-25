package ai.neargo.shop.product.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 由「主体 + 门店 + SKU」定位服务商品：服务事实与服务定义共用这一处，归属、门店、类型的判定只写一遍。
 * 调用方负责数据范围（{@code DataScopeContext.executeWithoutScope}）与事务。
 */
@Component
public class ServiceGoods {
    /**
     * 本市场：SKU 以这个市场的那一行为准。按部署配置 {@code shop.merchant.default-market}（正式环境 TW），
     * 不写死；没配时与 {@code StoreMarkets} 一样回落 CN。手工构造（单测）时也是 CN。
     */
    private String homeMarket = "CN";

    @Value("${shop.merchant.default-market:CN}")
    void setHomeMarket(String market) {
        this.homeMarket = market.trim().toUpperCase(Locale.ROOT);
    }

    private final SkuMapper skus;
    private final GoodsMapper goods;

    public ServiceGoods(SkuMapper skus, GoodsMapper goods) {
        this.skus = skus;
        this.goods = goods;
    }

    /** 服务商品与它的 SKU。 */
    public record Resolved(PrdGoods goods, PrdSku sku) { }

    /**
     * 定位服务商品；{@code lock} 为真时锁住商品行（与商家保存商品同一把锁）。
     * 参数不合法 400；SKU 不属于这个主体、商品不在这家门店或不是服务 404。
     */
    public Resolved resolve(String entityNo, String storeNo, String skuNo, boolean lock) {
        if (!valid(entityNo) || !valid(storeNo) || !valid(skuNo)) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        var sku = skus.selectOne(Wrappers.<PrdSku>lambdaQuery()
                .select(PrdSku::getSkuNo, PrdSku::getGoodsNo, PrdSku::getEntityNo, PrdSku::getVersion)
                .eq(PrdSku::getTenantNo, "MAIN").eq(PrdSku::getEntityNo, entityNo)
                .eq(PrdSku::getMarket, homeMarket).eq(PrdSku::getSkuNo, skuNo));
        if (sku == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        var product = goods.selectOne(Wrappers.<PrdGoods>lambdaQuery()
                .select(PrdGoods::getGoodsNo, PrdGoods::getEntityNo, PrdGoods::getStoreNo,
                        PrdGoods::getType, PrdGoods::getDurationMin, PrdGoods::getVersion)
                .eq(PrdGoods::getTenantNo, "MAIN").eq(PrdGoods::getEntityNo, entityNo)
                .eq(PrdGoods::getGoodsNo, sku.getGoodsNo()).eq(PrdGoods::getStoreNo, storeNo)
                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
        if (product == null || !GoodsKinds.TYPE_SERVICE.equals(product.getType())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return new Resolved(product, sku);
    }

    /** 本店在售、已过审的服务在本市场的全部 SKU 号，按商品、规格的建立顺序。门店层的上下架由报价判。 */
    public List<String> onSaleSkus(String entityNo, String storeNo) {
        var goodsNos = goods.selectList(Wrappers.<PrdGoods>lambdaQuery().select(PrdGoods::getGoodsNo)
                .eq(PrdGoods::getTenantNo, "MAIN").eq(PrdGoods::getEntityNo, entityNo)
                .eq(PrdGoods::getStoreNo, storeNo).eq(PrdGoods::getType, GoodsKinds.TYPE_SERVICE)
                .eq(PrdGoods::getOnSale, 1).eq(PrdGoods::getAuditStatus, GoodsKinds.APPROVED)
                .orderByAsc(PrdGoods::getId)).stream().map(PrdGoods::getGoodsNo).toList();
        if (goodsNos.isEmpty()) { return List.of(); }
        return skus.selectList(Wrappers.<PrdSku>lambdaQuery().select(PrdSku::getSkuNo, PrdSku::getGoodsNo)
                .eq(PrdSku::getTenantNo, "MAIN").eq(PrdSku::getEntityNo, entityNo)
                .eq(PrdSku::getMarket, homeMarket).in(PrdSku::getGoodsNo, goodsNos).orderByAsc(PrdSku::getId))
                .stream().sorted(Comparator.comparingInt(sku -> goodsNos.indexOf(sku.getGoodsNo())))
                .map(PrdSku::getSkuNo).toList();
    }

    /** 这件商品在本市场有几个 SKU（按 SKU 发布服务定义时决定写默认行还是覆盖行）。 */
    public long skuCount(String entityNo, String goodsNo) {
        return skus.selectCount(Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getTenantNo, "MAIN")
                .eq(PrdSku::getEntityNo, entityNo).eq(PrdSku::getMarket, homeMarket).eq(PrdSku::getGoodsNo, goodsNo));
    }

    private static boolean valid(String value) { return value != null && !value.isBlank() && value.length() <= 32; }
}
