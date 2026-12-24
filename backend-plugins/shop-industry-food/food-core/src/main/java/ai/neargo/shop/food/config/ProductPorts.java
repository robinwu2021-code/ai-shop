package ai.neargo.shop.food.config;

import ai.neargo.shop.food.service.support.LazyPort;
import ai.neargo.shop.spi.product.industry.BundlePort;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import ai.neargo.shop.spi.product.industry.StationRoutePort;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import org.springframework.beans.factory.ObjectProvider;

/** 商品模块给行业用的写端口，首次调用时才取。 */
public final class ProductPorts {
    private final IndustryGoodsPort goods;
    private final OptionSpecPort options;
    private final StationRoutePort routes;
    private final StoreMenuPort menus;
    private final SalesQuotaPort quotas;
    private final BundlePort bundles;
    private final ModifierPort modifiers;

    ProductPorts(ObjectProvider<IndustryGoodsPort> goods, ObjectProvider<OptionSpecPort> options,
            ObjectProvider<StationRoutePort> routes, ObjectProvider<StoreMenuPort> menus,
            ObjectProvider<SalesQuotaPort> quotas, ObjectProvider<BundlePort> bundles,
            ObjectProvider<ModifierPort> modifiers) {
        this.goods = LazyPort.of(IndustryGoodsPort.class, goods);
        this.options = LazyPort.of(OptionSpecPort.class, options);
        this.routes = LazyPort.of(StationRoutePort.class, routes);
        this.menus = LazyPort.of(StoreMenuPort.class, menus);
        this.quotas = LazyPort.of(SalesQuotaPort.class, quotas);
        this.bundles = LazyPort.of(BundlePort.class, bundles);
        this.modifiers = LazyPort.of(ModifierPort.class, modifiers);
    }

    IndustryGoodsPort goods() {
        return goods;
    }

    OptionSpecPort options() {
        return options;
    }

    StationRoutePort routes() {
        return routes;
    }

    StoreMenuPort menus() {
        return menus;
    }

    SalesQuotaPort quotas() {
        return quotas;
    }

    BundlePort bundles() {
        return bundles;
    }

    ModifierPort modifiers() {
        return modifiers;
    }
}
