package ai.neargo.shop.product.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.StoreGoodsQuotePort;
import java.util.List;
import org.springframework.stereotype.Component;

/** 与门店订单建单比价同走 {@link GoodsQueryPort#bookingSnapshot}，闪购时两边的价才一致。 */
@Component
public class StoreGoodsQuotePortImpl implements StoreGoodsQuotePort {
    private final GoodsQueryPort goods;
    private final SaleRestrictionPort restrictions;

    public StoreGoodsQuotePortImpl(GoodsQueryPort goods, SaleRestrictionPort restrictions) {
        this.goods = goods;
        this.restrictions = restrictions;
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
        var restricted = restrictions.states(storeNo, List.of(sku.skuNo())).get(sku.skuNo());
        return new Quote(sku.skuNo(), sku.goodsNo(), sku.title(), sku.price(), restricted != null && restricted.paused());
    }
}
