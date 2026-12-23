package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;

import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.ServiceEntitlementMapper;
import ai.neargo.shop.food.mapper.ServiceFormMapper;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.ConfigRevisionService;
import ai.neargo.shop.food.service.ServiceEntitlementService;
import ai.neargo.shop.food.service.ServiceSlotService;
import ai.neargo.shop.food.service.impl.ServiceEntitlementServiceImpl;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

import javax.sql.DataSource;

/**
 * Buffet quota and banquet planning are opt-in and require real admission, menu, material, market,
 * quote and capacity owners.
 */
@AutoConfiguration(after = FoodBusinessOperationsConfiguration.class,
        afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration")
@ConditionalOnProperty(
        name = {"shop.food.enabled", "shop.food.service-entitlements.enabled"},
        havingValue = "true")
public class FoodServiceEntitlementAutoConfiguration {
    /** 人头权益与宴会方案在行业库：点名行业句柄的数据源，不再落到未点名的主库。 */
    @Bean
    @ConditionalOnBean(name = ModuleDataSources.INDUSTRY_DATA_SOURCE)
    @ConditionalOnMissingBean(ServiceEntitlementMapper.class)
    ServiceEntitlementMapper serviceEntitlementMapper(
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource source) {
        return new ServiceEntitlementMapper(source);
    }

    @Bean
    @ConditionalOnBean({
        ServiceEntitlementMapper.class,
        ServiceFormMapper.class,
        FoodBusinessOperationsMapper.class,
        ConfigRevisionService.class,
        ai.neargo.shop.food.spi.FoodMaterialSource.class,
        CatalogPriceSourcePort.class,
        PricingCheckoutPort.class,
        CheckCartService.class,
        ServiceSlotService.class,
        StoreCardQueryPort.class,
        ObjectMapper.class
    })
    @ConditionalOnMissingBean(ServiceEntitlementService.class)
    ServiceEntitlementServiceImpl serviceEntitlementService(
            ServiceEntitlementMapper mapper,
            ServiceFormMapper forms,
            FoodBusinessOperationsMapper operations,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager,
            ConfigRevisionService revisions,
            ai.neargo.shop.food.spi.FoodMaterialSource materials,
            CatalogPriceSourcePort markets,
            PricingCheckoutPort quotes,
            CheckCartService carts,
            ServiceSlotService slots,
            StoreCardQueryPort stores,
            ObjectMapper json,
            ObjectProvider<Clock> clocks) {
        return new ServiceEntitlementServiceImpl(
                mapper,
                forms,
                operations,
                manager,
                industryManager,
                revisions,
                materials.port(),
                markets,
                quotes,
                carts,
                slots,
                stores,
                json,
                clocks.getIfAvailable(Clock::systemUTC));
    }
}
