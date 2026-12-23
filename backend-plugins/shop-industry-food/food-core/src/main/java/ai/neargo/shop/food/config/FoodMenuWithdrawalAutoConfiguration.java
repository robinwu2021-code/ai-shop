package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.service.MenuWithdrawalSourceService;
import ai.neargo.shop.food.service.impl.MenuWithdrawalSourceServiceImpl;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@AutoConfiguration(after = FoodAutoConfiguration.class,
        afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration")
@ConditionalOnProperty(
        name = {"shop.food.enabled", "shop.commerce.catalog.withdrawal.enabled"},
        havingValue = "true")
public class FoodMenuWithdrawalAutoConfiguration {
    @Bean
    @ConditionalOnBean({
        ProductPorts.class,
        ConfigRevisionMapper.class,
        OperationReceiptMapper.class,
        ObjectMapper.class
    })
    MenuWithdrawalSourceService menuWithdrawalSourceService(
            ProductPorts ports,
            ConfigRevisionMapper revisions,
            OperationReceiptMapper actions,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager) {
        return new MenuWithdrawalSourceServiceImpl(
                ports.menus(), revisions, actions, json, manager, Clock.systemUTC());
    }
}
