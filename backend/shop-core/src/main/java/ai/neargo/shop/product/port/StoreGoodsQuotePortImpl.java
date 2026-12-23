package ai.neargo.shop.product.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.StoreGoodsQuotePort;
import org.springframework.stereotype.Component;

/** 与门店订单建单比价同走 {@link GoodsQueryPort#bookingSnapshot}，闪购时两边的价才一致。 */
@Component
public class StoreGoodsQuotePortImpl implements StoreGoodsQuotePort {
    private final GoodsQueryPort goods;

    public StoreGoodsQuotePortImpl(GoodsQueryPort goods) {
        this.goods = goods;
    }

    @Override
    public Quote get(String entityNo, String storeNo, String skuNo) {
        var sku = goods.bookingSnapshot(entityNo, storeNo, skuNo);
        if (sku == null || !sku.onSale() || !entityNo.equals(sku.merchantNo())
                || sku.storeNo() != null && !storeNo.equals(sku.storeNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (!GoodsTypes.physical(sku.categoryType())) {
            throw BizException.of(ErrorCode.GOODS_KIND_NOT_SELLABLE, sku.title());
        }
        return new Quote(sku.skuNo(), sku.goodsNo(), sku.price());
    }
}
