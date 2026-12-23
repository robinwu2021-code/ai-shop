package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.mapper.DiningIdentityMappers.DeviceMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.service.impl.DiningIdentityServiceImpl;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/** 点餐屏登记与代客会话：设备、会话、防重都在行业库，同一个行业事务。 */
@AutoConfiguration(afterName = "ai.neargo.shop.food.config.FoodAutoConfiguration")
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class DiningIdentityAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(DiningIdentityService.class)
    DiningIdentityService diningIdentityService(
            DeviceMapper devices,
            OperationReceiptMapper operations,
            GuestSessionMapper sessions,
            CheckMapper checks,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            ObjectMapper json) {
        return new DiningIdentityServiceImpl(
                devices,
                operations,
                sessions,
                checks,
                manager,
                json,
                Clock.systemUTC());
    }
}
