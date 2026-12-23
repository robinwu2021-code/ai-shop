package ai.neargo.shop.food.config;

import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.FoodServiceCallServiceImpl;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.realtime.RealtimeNotifier;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeDeliveryMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeRuleMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.impl.FoodNoticeServiceImpl;
import ai.neargo.shop.food.service.support.FoodNoticeConsumer;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/**
 * 门店通知（TDD-餐饮点餐事件与旁路 P4）。只在嵌入部署装配：消费者要和发件箱同进程，规则与领取端点也在这个进程；
 * 独立部署时消费者在网关、表在餐饮服务，要先补内部接口，端点这时回依赖不可用。
 */
@AutoConfiguration(afterName = {
    "ai.neargo.shop.food.config.FoodAutoConfiguration",
    "ai.neargo.shop.food.config.FoodKdsAutoConfiguration"
})
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
@ConditionalOnProperty(prefix = "shop.food", name = "deployment", havingValue = "embedded", matchIfMissing = true)
public class FoodNoticeAutoConfiguration {
    @Bean
    FoodNoticeServiceImpl foodNoticeService(NoticeRuleMapper rules, NoticeDeliveryMapper deliveries,
            FoodKdsMapper devices, TableOccupancyMapper occupancies, TableMapper tables, OrderBatchMapper batches,
            ObjectMapper json, @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industry,
            ObjectProvider<RealtimeNotifier> realtime) {
        var service = new FoodNoticeServiceImpl(rules, deliveries, devices,
                new FoodNoticeServiceImpl.Places(occupancies, tables, batches), json, industry, Clock.systemUTC());
        realtime.ifAvailable(service::setRealtime);
        return service;
    }

    @Bean
    FoodServiceCallService foodServiceCallService(FoodTableViewService tables, GuestSessionMapper sessions,
            OrderBatchMapper batches, ObjectProvider<StoreOperationService> policies, OperationReceiptMapper actions,
            ObjectProvider<TableOccupancyOperations> occupancies,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new FoodServiceCallServiceImpl(tables, sessions, batches,
                new PrepayDiningBatches(batches, policies.getIfAvailable(), Clock.systemUTC())
                        .withOccupancies(occupancies::getIfAvailable), actions, publisher,
                manager, Clock.systemUTC());
    }

    @Bean
    FoodNoticeConsumer foodNoticeConsumer(FoodNoticeServiceImpl notices) {
        return new FoodNoticeConsumer(notices);
    }
}
