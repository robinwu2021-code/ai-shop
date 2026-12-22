package ai.neargo.shop.food.config;

import ai.neargo.shop.food.service.support.LazyPort;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import org.springframework.beans.factory.ObjectProvider;

/** 商品模块给行业用的写端口，首次调用时才取。 */
public final class ProductPorts {
    private final IndustryGoodsPort goods;
    private final OptionSpecPort options;

    ProductPorts(ObjectProvider<IndustryGoodsPort> goods, ObjectProvider<OptionSpecPort> options) {
        this.goods = LazyPort.of(IndustryGoodsPort.class, goods);
        this.options = LazyPort.of(OptionSpecPort.class, options);
    }

    IndustryGoodsPort goods() {
        return goods;
    }

    OptionSpecPort options() {
        return options;
    }
}
