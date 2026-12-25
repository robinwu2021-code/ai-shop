package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import ai.neargo.shop.spi.product.StoreGoodsQuotePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.springframework.beans.factory.ObjectProvider;

/** 服务项目、随单商品的当前门店价与主体的收银币种，都现查零售（价格归零售，美业不自定价）。 */
public final class StorePrices {
    private final ObjectProvider<ServiceProductFactsPort> products;
    private final ObjectProvider<StoreGoodsQuotePort> goods;
    private final ObjectProvider<MerchantQueryPort> merchants;
    private final ObjectProvider<MarketPort> markets;

    public StorePrices(ObjectProvider<ServiceProductFactsPort> products, ObjectProvider<StoreGoodsQuotePort> goods,
            ObjectProvider<MerchantQueryPort> merchants, ObjectProvider<MarketPort> markets) {
        this.products = products;
        this.goods = goods;
        this.merchants = merchants;
        this.markets = markets;
    }

    /** 一个 SKU 的商品号与门店价（最小货币单位）。 */
    public record Price(String goodsNo, long minor) {}

    public Price price(String entity, String store, String sku) {
        var fact = products.getObject().get(entity, store, sku);
        return new Price(fact.goodsNo(), fact.priceMinor());
    }

    /** 本店在售实物的门店价；下架、不是实物的由零售拒绝。 */
    public Price goods(String entity, String store, String sku) {
        var quote = goods.getObject().get(entity, store, sku);
        return new Price(quote.goodsNo(), quote.priceMinor());
    }

    /**
     * 能不能往服务单上加：下架、不是实物、临时停售的现在就拒，不等到结账。限量不在这里判：这张服务单没付的那张单可能正占着，
     * 由结账时零售统一判。
     */
    public void requireAddable(String entity, String store, String sku) {
        var quote = goods.getObject().get(entity, store, sku);
        if (quote.salePaused()) throw BizException.of(ErrorCode.GOODS_SALE_PAUSED, quote.title());
    }

    /** 币种取主体所在市场（与零售收银同源）。 */
    public String currency(String entity) {
        return market(entity).currency();
    }

    /** 门店当地时区，同样取主体所在市场。 */
    public String timeZone(String entity) {
        return market(entity).timeZone();
    }

    /** 主体所在市场；没有或停用的当作不存在。 */
    public MarketPort.MarketBrief market(String entity) {
        return markets.getObject().find(merchants.getObject().marketOf(entity))
                .filter(MarketPort.MarketBrief::enabled)
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }
}
