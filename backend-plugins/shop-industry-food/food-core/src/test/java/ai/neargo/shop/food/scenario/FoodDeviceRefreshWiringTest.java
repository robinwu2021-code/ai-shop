package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.broker.MessageBroker;
import ai.neargo.shop.food.config.FoodKdsAutoConfiguration;
import ai.neargo.shop.food.service.FoodStationRuntimeService;
import ai.neargo.shop.food.service.support.BrokerFoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;

/**
 * 设备刷新器的装配（TDD-餐饮点餐事件与旁路 §1 顺带发现）：核心只在配了消息中间件时建广播刷新器；
 * 本进程刷新器只在接请求那一侧定义一处，核心不再另建一个。
 */
class FoodDeviceRefreshWiringTest {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withPropertyValues("shop.food.enabled=true")
                    .withBean(ModuleDataSources.INDUSTRY_DATA_SOURCE, DataSource.class, () -> mock(DataSource.class))
                    .withBean(ModuleDataSources.INDUSTRY_TX_MANAGER, PlatformTransactionManager.class,
                            () -> mock(PlatformTransactionManager.class))
                    .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
                    .withConfiguration(AutoConfigurations.of(FoodKdsAutoConfiguration.class));

    @Test
    void brokerPresentBroadcastsAndTheStationServiceUsesIt() {
        runner.withBean(MessageBroker.class, () -> mock(MessageBroker.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FoodDeviceRefresh.class);
            var refresh = context.getBean(FoodDeviceRefresh.class);
            assertThat(refresh).isInstanceOf(BrokerFoodDeviceRefresh.class);
            assertThat(ReflectionTestUtils.getField(context.getBean(FoodStationRuntimeService.class), "refresh"))
                    .isSameAs(refresh);
        });
    }

    @Test
    void withoutBrokerTheCoreDefinesNoInProcessRefresherOfItsOwn() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(FoodDeviceRefresh.class)
                .hasSingleBean(FoodStationRuntimeService.class));
    }

    @Test
    void withoutBrokerTheStationServiceTakesTheRequestSideRefresher() {
        var requestSide = mock(FoodDeviceRefresh.class);
        runner.withBean(FoodDeviceRefresh.class, () -> requestSide).run(context ->
                assertThat(ReflectionTestUtils.getField(context.getBean(FoodStationRuntimeService.class), "refresh"))
                        .isSameAs(requestSide));
    }
}
