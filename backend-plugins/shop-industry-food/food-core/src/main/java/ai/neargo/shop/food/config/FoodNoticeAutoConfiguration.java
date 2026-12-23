package ai.neargo.shop.food.config;

import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.FoodServiceCallServiceImpl;
import ai.neargo.shop.food.service.impl.FoodPickupCallServiceImpl;
import ai.neargo.shop.food.service.support.NoticeInbox;
import ai.neargo.shop.food.service.support.PickupReadiness;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.realtime.RealtimeMailbox;
import ai.neargo.shop.realtime.RealtimeNotifier;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeDeliveryMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeRuleMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.impl.FoodNoticeServiceImpl;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/**
 * 门店通知（TDD-餐饮点餐事件与旁路 P4）。表在哪个进程，服务就在哪个进程：嵌入部署是本进程，独立部署是餐饮服务。
 * 消费者、页面端点与清理任务在接请求的一侧（{@code FoodNoticeWebAutoConfiguration}）。
 */
@AutoConfiguration(afterName = {
    "ai.neargo.shop.food.config.FoodAutoConfiguration",
    "ai.neargo.shop.food.config.FoodKdsAutoConfiguration"
})
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class FoodNoticeAutoConfiguration {
    @Bean
    FoodNoticeServiceImpl foodNoticeService(NoticeRuleMapper rules, NoticeDeliveryMapper deliveries,
            FoodKdsMapper devices, TableOccupancyMapper occupancies, TableMapper tables, OrderBatchMapper batches,
            ObjectMapper json, @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industry,
            ObjectProvider<RealtimeNotifier> realtime, ObjectProvider<CatalogPriceSourcePort> markets,
            ObjectProvider<RealtimeMailbox> inbox, FoodPickupCallServiceImpl pickups) {
        var service = new FoodNoticeServiceImpl(rules, deliveries, devices,
                new FoodNoticeServiceImpl.Places(occupancies, tables, batches), json, industry, Clock.systemUTC());
        realtime.ifAvailable(service::setRealtime);
        service.setMarkets(markets::getIfAvailable);
        service.setInbox(new NoticeInbox(inbox::getIfAvailable));
        service.setPickups(pickups);
        return service;
    }

    @Bean
    FoodPickupCallServiceImpl foodPickupCallService(OrderBatchMapper batches, CoreOrderBindingMapper bindings,
            NoticeRuleMapper rules, PickupReadiness readiness, ObjectProvider<RealtimeMailbox> inbox,
            ObjectProvider<CatalogPriceSourcePort> markets) {
        return new FoodPickupCallServiceImpl(new FoodPickupCallServiceImpl.Sources(batches, bindings, rules),
                readiness, inbox::getIfAvailable, markets::getIfAvailable, Clock.systemUTC());
    }

    @Bean
    PickupReadiness pickupReadiness(KitchenTicketMapper tickets, KitchenTaskMapper tasks, KitchenEventMapper events,
            OrderLineMapper lines, OrderComponentMapper components, ReturnItemMapper returns, PickupReceipts receipts) {
        return new PickupReadiness(new PickupReadiness.Kitchen(tickets, tasks, events),
                new PickupReadiness.Ordered(lines, components, returns), receipts::writtenOff);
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
}
