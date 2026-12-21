package ai.neargo.shop.food.config;

import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.biz.BizCheckStreamController;
import ai.neargo.shop.food.api.mp.MpTableController;
import ai.neargo.shop.food.api.stream.FoodTableStreamTransport;
import ai.neargo.shop.food.api.stream.FoodTableStreamTransportImpl;
import ai.neargo.shop.food.event.FoodTableSyncConsumer;
import ai.neargo.shop.food.foodclient.RemoteFoodTableViewService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodTableViewInternalApi;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

/**
 * 桌面同步（TDD-餐饮点餐事件与旁路 P3）。和厨显一样，推送连接与同步消费者都在接请求的进程里：
 * 嵌入部署就在本进程；独立部署在网关侧，会话核验、批次查预点单经内部接口调餐饮核心，信号在网关进程内传递。
 */
@AutoConfiguration(
        afterName = {
            "ai.neargo.shop.food.config.FoodAutoConfiguration",
            "ai.neargo.shop.food.config.FoodKdsAutoConfiguration",
            "ai.neargo.shop.food.config.FoodWebAutoConfiguration",
            "ai.neargo.shop.food.config.FoodKdsWebAutoConfiguration"
        })
@ConditionalOnFoodWebEnabled
@Profile("api")
@Conditional(FoodWebAutoConfiguration.PolicyEnabled.class)
public class FoodTableSyncWebAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FoodTableViewService.class)
    @ConditionalOnProperty(prefix = "shop.food", name = "deployment", havingValue = "standalone")
    FoodTableViewService remoteFoodTableViewService(InternalHttp http) {
        return new RemoteFoodTableViewService(
                http.client(ServiceName.FOOD, FoodTableViewInternalApi.class, Duration.ofSeconds(5)));
    }

    @Bean
    @ConditionalOnBean({FoodTableViewService.class, FoodDeviceRefresh.class})
    @ConditionalOnMissingBean(FoodTableStreamTransport.class)
    FoodTableStreamTransport foodTableStreamTransport(FoodTableViewService views, FoodDeviceRefresh refresh) {
        return new FoodTableStreamTransportImpl(views, refresh);
    }

    @Bean
    @ConditionalOnBean(FoodTableStreamTransport.class)
    @ConditionalOnMissingBean(MpTableController.class)
    MpTableController mpTableController(FoodTableViewService views, FoodTableStreamTransport streams) {
        return new MpTableController(views, streams);
    }

    @Bean
    @ConditionalOnBean({FoodTableStreamTransport.class, StoreDirectoryPort.class})
    @ConditionalOnMissingBean(BizCheckStreamController.class)
    BizCheckStreamController bizCheckStreamController(
            FoodTableStreamTransport streams, StoreDirectoryPort stores, FoodRequestScopeValidator validator) {
        return new BizCheckStreamController(streams, stores, validator);
    }

    @Bean
    @ConditionalOnBean({FoodTableViewService.class, FoodDeviceRefresh.class})
    @ConditionalOnMissingBean(FoodTableSyncConsumer.class)
    FoodTableSyncConsumer foodTableSyncConsumer(
            FoodDeviceRefresh refresh, FoodTableViewService views, ObjectMapper json) {
        return new FoodTableSyncConsumer(refresh, views, json);
    }
}
