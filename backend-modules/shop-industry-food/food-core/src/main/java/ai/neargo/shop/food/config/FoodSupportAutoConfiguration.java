package ai.neargo.shop.food.config;

import ai.neargo.shop.food.service.BusinessOperationsService;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.FoodKdsService;
import ai.neargo.shop.food.service.FoodSupportService;
import ai.neargo.shop.food.service.impl.FoodSupportServiceImpl;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import ai.neargo.shop.spi.printing.PrintPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.util.ClassUtils;

import java.util.Map;

/** Exposes original runtime readiness through an API-only contract. */
@AutoConfiguration(
        afterName = {
            "ai.neargo.shop.food.config.FoodAutoConfiguration",
            "ai.neargo.shop.food.config.FoodBusinessOperationsConfiguration"
        })
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class FoodSupportAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FoodSupportService.class)
    FoodSupportService foodSupportService(
            ObjectProvider<FoodSchemaReady> schemas,
            ObjectProvider<IndustryOrderPort> orders,
            ObjectProvider<PricingCheckoutPort> pricing,
            ObjectProvider<InventoryDemandPlanPort> inventory,
            ObjectProvider<ai.neargo.shop.food.spi.FoodMaterialSource> materials,
            ObjectProvider<ai.neargo.shop.spi.food.FoodLocalStockPort> localStock,
            @org.springframework.beans.factory.annotation.Value("${shop.food.local-stock.enabled:false}")boolean local,
            ObjectProvider<PrintPort> printing,
            ObjectProvider<DiningOrderService> dining,
            ObjectProvider<DiningIdentityService> identity,
            ObjectProvider<FoodKdsService> kds,
            BusinessOperationsService operations) {
        return new FoodSupportServiceImpl(
                ClassUtils.isPresent("ai.neargo.shop.food.server.FoodApplication", getClass().getClassLoader())
                        ? "STANDALONE" : "EMBEDDED",
                schemas,
                Map.of(
                        "original-order",
                        orders,
                        "shared-pricing",
                        pricing,
                        "exact-inventory",
                        local?localStock:inventory,
                        "inventory-catalog",
                        materials,
                        "printing",
                        printing,
                        "dining-order",
                        dining,
                        "dining-identity",
                        identity,
                        "kds",
                        kds),
                operations);
    }
}
