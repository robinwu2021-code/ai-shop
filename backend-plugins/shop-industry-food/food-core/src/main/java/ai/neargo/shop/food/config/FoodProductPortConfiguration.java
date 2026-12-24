package ai.neargo.shop.food.config;

import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.spi.product.industry.BundlePort;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import ai.neargo.shop.spi.product.industry.StationRoutePort;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/**
 * 菜品、选配等存在商品模块的表里，餐饮只经端口读写（TDD-餐饮F1商品并入prd）。
 * 餐饮单独部署时进程里没有商品模块：能启动，用到这些端口时报错。
 */
@Configuration(proxyBeanMethods = false)
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
class FoodProductPortConfiguration {
    @Bean
    ProductPorts productPorts(ObjectProvider<IndustryGoodsPort> goods, ObjectProvider<OptionSpecPort> options,
            ObjectProvider<StationRoutePort> routes, ObjectProvider<StoreMenuPort> menus,
            ObjectProvider<SalesQuotaPort> quotas, ObjectProvider<BundlePort> bundles,
            ObjectProvider<ModifierPort> modifiers) {
        return new ProductPorts(goods, options, routes, menus, quotas, bundles, modifiers);
    }

    @Bean
    DishProfiles dishProfiles(ProductPorts ports, ObjectMapper json) {
        return new DishProfiles(ports.goods(), json);
    }
}
