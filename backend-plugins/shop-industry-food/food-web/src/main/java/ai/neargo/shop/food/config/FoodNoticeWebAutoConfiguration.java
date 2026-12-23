package ai.neargo.shop.food.config;

import ai.neargo.shop.food.event.FoodNoticeConsumer;
import ai.neargo.shop.food.foodclient.RemoteFoodNoticeService;
import ai.neargo.shop.food.job.FoodNoticeExpiryJob;
import ai.neargo.shop.food.service.FoodNoticeService;
import ai.neargo.shop.food.spi.FoodNoticeInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

import java.time.Duration;

/**
 * 门店通知接请求的一侧：消费者 {@code food-notice-v1} 和发件箱同进程，清理任务和别的餐饮任务同进程。
 * 嵌入部署用本进程的服务；独立部署经 {@link FoodNoticeInternalApi} 调餐饮服务，顾客叫人也走这里。
 */
@AutoConfiguration(afterName = {
    "ai.neargo.shop.food.config.FoodAutoConfiguration",
    "ai.neargo.shop.food.config.FoodNoticeAutoConfiguration"
})
@ConditionalOnFoodWebEnabled
@Profile({"api", "ops", "worker"})
@Import(FoodNoticeExpiryJob.class)
public class FoodNoticeWebAutoConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "shop.food", name = "deployment", havingValue = "standalone")
    @ConditionalOnBean(InternalHttp.class)
    @ConditionalOnMissingBean(FoodNoticeService.class)
    RemoteFoodNoticeService remoteFoodNoticeService(InternalHttp http) {
        return new RemoteFoodNoticeService(
                http.client(ServiceName.FOOD, FoodNoticeInternalApi.class, Duration.ofSeconds(5)));
    }

    @Bean
    @ConditionalOnBean(FoodNoticeService.class)
    @ConditionalOnMissingBean(FoodNoticeConsumer.class)
    FoodNoticeConsumer foodNoticeConsumer(FoodNoticeService notices) {
        return new FoodNoticeConsumer(notices);
    }
}
