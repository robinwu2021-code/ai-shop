package ai.neargo.shop.food.config;

import ai.neargo.shop.food.event.FoodPrintConsumer;
import ai.neargo.shop.food.foodclient.RemoteFoodPrintService;
import ai.neargo.shop.food.port.RemoteFoodPrintSourceFactsPort;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.spi.FoodPrintFactsInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

/**
 * 餐饮打印接请求的一侧（TDD-餐饮点餐事件与旁路 P2a、P2b·K2），开了打印中心时装配。
 *
 * <ul>
 *   <li>打印消费者 {@code food-print-v1}：和厨显、桌面同步一样在接请求的进程。嵌入部署用本进程的冻结服务；
 *   <li>独立部署（网关侧）：冻结服务与打印来源端口都换成经 {@link FoodPrintFactsInternalApi} 调餐饮服务的实现，
 *       打印中心照常按来源类型找到端口。
 * </ul>
 */
@AutoConfiguration(afterName = {
    "ai.neargo.shop.food.config.FoodAutoConfiguration",
    "ai.neargo.shop.food.config.FoodPrintAutoConfiguration"
})
@ConditionalOnFoodWebEnabled
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
@Profile({"api", "ops", "worker"})
public class FoodPrintWebAutoConfiguration {
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "shop.food", name = "deployment", havingValue = "standalone")
    @ConditionalOnBean(InternalHttp.class)
    static class Standalone {
        @Bean
        FoodPrintFactsInternalApi foodPrintFactsInternalApi(InternalHttp http) {
            return http.client(ServiceName.FOOD, FoodPrintFactsInternalApi.class, Duration.ofSeconds(10));
        }

        @Bean
        @ConditionalOnMissingBean(FoodPrintService.class)
        FoodPrintService remoteFoodPrintService(FoodPrintFactsInternalApi api) {
            return new RemoteFoodPrintService(api);
        }

        @Bean
        RemoteFoodPrintSourceFactsPort remoteFoodPrintSourceFactsPort(FoodPrintFactsInternalApi api) {
            return new RemoteFoodPrintSourceFactsPort(api);
        }
    }

    @Bean
    @ConditionalOnBean(FoodPrintService.class)
    @ConditionalOnMissingBean(FoodPrintConsumer.class)
    FoodPrintConsumer foodPrintConsumer(FoodPrintService prints, ObjectProvider<KitchenTaskService> kitchen,
            ObjectMapper json) {
        return new FoodPrintConsumer(prints, kitchen::getIfAvailable, json);
    }
}
