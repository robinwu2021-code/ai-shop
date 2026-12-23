package ai.neargo.shop.food.config;

import ai.neargo.shop.food.foodclient.FoodScopeSigningConfiguration;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionInternalApi;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

import java.time.Duration;

/** 餐饮独立部署时，零售问「这批收清没有」走内部接口；补扫在 worker 上跑，所以不放进只有 api、ops 的客户端配置。 */
@AutoConfiguration
@Import(FoodScopeSigningConfiguration.class)
@ConditionalOnFoodWebEnabled
@ConditionalOnProperty(name = "shop.food.deployment", havingValue = "standalone")
@ConditionalOnBean(InternalHttp.class)
@Profile({"api", "ops", "worker"})
public class FoodBatchCollectionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(IndustryBatchCollectionPort.class)
    IndustryBatchCollectionPort remoteFoodBatchCollections(InternalHttp http) {
        var api = http.client(ServiceName.FOOD, IndustryBatchCollectionInternalApi.class, Duration.ofSeconds(5));
        return (entityNo, storeNo, batchNos) -> ServiceCalls.call(ServiceName.FOOD,
                () -> api.list(new IndustryBatchCollectionInternalApi.Query(entityNo, storeNo, batchNos)));
    }
}
