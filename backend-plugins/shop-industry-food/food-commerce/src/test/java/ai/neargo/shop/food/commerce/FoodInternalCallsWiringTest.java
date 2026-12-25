package ai.neargo.shop.food.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.food.commerce.api.internal.InternalFoodChannelFulfillmentController;
import ai.neargo.shop.food.commerce.api.internal.InternalFoodSourceWithdrawalController;
import ai.neargo.shop.food.commerce.config.FoodCatalogInternalAutoConfiguration;
import ai.neargo.shop.food.commerce.config.FoodWithdrawalInternalAutoConfiguration;
import ai.neargo.shop.food.commerce.port.FoodChannelFulfillmentSourcePortImpl;
import ai.neargo.shop.food.commerce.port.FoodSourceWithdrawalProvider;
import ai.neargo.shop.svc.SystemScopedInternalCalls;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/** 同一进程里还有别家的入站校验（例如零售渠道）时，餐饮入口必须拿到餐饮自己的那一个；只有别家的在，入口不得开。 */
class FoodInternalCallsWiringTest {
    private static WebApplicationContextRunner runner(Class<?>... configurations) {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(configurations))
                .withPropertyValues(
                        "shop.food.commerce.internal.enabled=true",
                        "shop.commerce.catalog.withdrawal.enabled=true")
                .withBean(
                        FoodChannelFulfillmentSourcePortImpl.class,
                        () -> mock(FoodChannelFulfillmentSourcePortImpl.class))
                .withBean(
                        FoodSourceWithdrawalProvider.class,
                        () -> mock(FoodSourceWithdrawalProvider.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(
                        "security",
                        SystemScopedInternalCalls.class,
                        () -> new SystemScopedInternalCalls("OTHER", null, null, Clock.systemUTC()));
    }

    @Test
    void foodControllersUseTheFoodKeysEvenBesideAnotherOwner() {
        runner(FoodCatalogInternalAutoConfiguration.class, FoodWithdrawalInternalAutoConfiguration.class)
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            var food = context.getBean("foodCommerceInternalSecurity");
                            for (var type :
                                    new Class<?>[] {
                                        InternalFoodChannelFulfillmentController.class,
                                        InternalFoodSourceWithdrawalController.class
                                    })
                                assertThat(ReflectionTestUtils.getField(context.getBean(type), "security"))
                                        .isSameAs(food);
                        });
    }

    @Test
    void anotherOwnersCheckDoesNotOpenTheFoodEntrance() {
        runner(FoodWithdrawalInternalAutoConfiguration.class)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(InternalFoodSourceWithdrawalController.class));
    }
}
