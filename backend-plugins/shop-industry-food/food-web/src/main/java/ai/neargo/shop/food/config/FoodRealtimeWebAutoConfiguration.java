package ai.neargo.shop.food.config;

import ai.neargo.shop.food.realtime.FoodRealtimeAuthorizer;
import ai.neargo.shop.food.realtime.FoodRealtimeDeviceVerifier;
import ai.neargo.shop.food.realtime.FoodRealtimeSessionVerifier;
import ai.neargo.shop.food.realtime.RealtimeFoodDeviceRefresh;
import ai.neargo.shop.food.service.FoodKdsService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.realtime.RealtimeNotifier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;

/**
 * 点餐接入实时通知模块（TDD-实时通知模块SSE §9 第二步）：餐饮业务代码的授权、门店设备核对、顾客会话核对，
 * 以及把设备刷新信号另经实时通知发送（原刷新器、厨显旧流、P3 桌面流都不变）。
 *
 * <p>实时通知模块没开时（{@code shop.realtime.enabled=false}，默认）这些 bean 都在，但没有连接会用到授权与核对，
 * 发送工具也什么都不发，餐饮行为与原来一样。
 */
@AutoConfiguration(afterName = {
    "ai.neargo.shop.food.config.FoodWebAutoConfiguration",
    "ai.neargo.shop.food.config.FoodKdsWebAutoConfiguration",
    "ai.neargo.shop.food.config.FoodTableSyncWebAutoConfiguration"
})
@ConditionalOnClass(RealtimeNotifier.class)
@ConditionalOnFoodWebEnabled
@Profile("api")
@Conditional(FoodWebAutoConfiguration.PolicyEnabled.class)
public class FoodRealtimeWebAutoConfiguration {

    @Bean
    FoodRealtimeAuthorizer foodRealtimeAuthorizer() {
        return new FoodRealtimeAuthorizer();
    }

    @Bean
    FoodRealtimeDeviceVerifier foodRealtimeDeviceVerifier(ObjectProvider<FoodKdsService> devices) {
        return new FoodRealtimeDeviceVerifier(devices::getIfAvailable);
    }

    @Bean
    FoodRealtimeSessionVerifier foodRealtimeSessionVerifier(ObjectProvider<FoodTableViewService> views) {
        return new FoodRealtimeSessionVerifier(views::getIfAvailable);
    }

    /** 本进程的设备刷新器（核心的广播版或网关的进程内版）外面包一层，另经实时通知发送 */
    @Bean
    static BeanPostProcessor foodRealtimeDeviceRefresh(ObjectProvider<RealtimeNotifier> notifier) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (!(bean instanceof FoodDeviceRefresh refresh) || bean instanceof RealtimeFoodDeviceRefresh)
                    return bean;
                RealtimeNotifier sender = notifier.getIfAvailable();
                return sender == null ? bean : new RealtimeFoodDeviceRefresh(refresh, sender);
            }
        };
    }
}
