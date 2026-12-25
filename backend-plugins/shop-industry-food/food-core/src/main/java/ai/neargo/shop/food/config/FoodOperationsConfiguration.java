package ai.neargo.shop.food.config;

import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.service.impl.UnpaidPickupServiceImpl;
import ai.neargo.shop.food.service.support.ReturnRefundRecords;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.food.service.support.KitchenTaskLabels;
import ai.neargo.shop.food.service.DiningOrderService;
import java.time.Clock;
import org.springframework.core.env.Environment;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.service.QueueService;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.DiningPickupVerificationService;
import ai.neargo.shop.food.service.impl.QueueServiceImpl;
import ai.neargo.shop.food.service.impl.DiningPickupVerificationServiceImpl;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.shop.food.service.KitchenReturnService;
import ai.neargo.shop.food.service.impl.ProductionConsumptionServiceImpl;
import ai.neargo.shop.food.service.impl.KitchenReturnServiceImpl;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import ai.neargo.shop.food.mapper.FoodMappers;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.impl.BusinessCloseServiceImpl;
import ai.neargo.shop.food.service.support.CarryRecheck;
import ai.neargo.shop.food.service.support.OrderRecoveryLease;
import ai.neargo.shop.food.service.support.BusinessDayFacts;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.UnbilledBatchReceivable;
import ai.neargo.shop.food.port.IndustryBatchCollectionPortImpl;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.food.service.impl.KitchenTaskServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Non-payment operations use original FOOD persistence and shared owners in both deployment forms. */
@Configuration(proxyBeanMethods=false)
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class FoodOperationsConfiguration {
    @Bean @ConditionalOnMissingBean(KitchenTaskService.class)
    KitchenTaskService kitchenTaskService(FoodMappers.OrderBatchMapper batches,FoodMappers.OrderLineMapper lines,
            FoodMappers.OrderComponentMapper components,FoodMappers.ConfigRevisionMapper revisions,
            FoodMappers.KitchenTicketMapper tickets,FoodMappers.KitchenTaskMapper tasks,
            FoodMappers.KitchenEventMapper events,FoodMappers.CourseMapper courses,FoodMappers.CheckMapper checks,
            FoodMappers.ReturnItemMapper returnItems,RequestIdempotencyPort idem,ObjectMapper json,
            // 出品整组（制作任务、出品单、服务事件、道次）在行业库（ADR-068 修订一）：厨房动作是行业库内的本地事务。
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            FoodMappers.CoreOrderBindingMapper bindings, FoodMappers.CoreLineAllocationMapper allocations) {
        return new KitchenTaskServiceImpl(batches,lines,components,revisions,tickets,tasks,events,courses,checks,
                returnItems,idem,json,manager,publisher,bindings,allocations);
    }
    @Bean
    KitchenTaskLabels kitchenTaskLabels(FoodMappers.TableOccupancyMapper occupancies, FoodMappers.TableMapper tables,
            ObjectProvider<GoodsCatalogQueryPort> goods) {
        return new KitchenTaskLabels(occupancies, tables, goods::getIfAvailable);
    }
    /** 日结 5 张表在行业库：写它们是行业库内的本地事务；收了多少、有哪些没处理在事务外读。 */
    @Bean @ConditionalOnMissingBean(BusinessCloseService.class)
    BusinessCloseService businessCloseService(FoodMappers.BusinessDayMapper days,FoodMappers.CloseRunMapper runs,
            FoodMappers.CloseBalanceMapper balances,FoodMappers.CloseExceptionMapper exceptions,
            FoodMappers.CloseAdjustmentMapper adjustments,FoodMappers.StorePolicyMapper policies,
            FoodMappers.OrderBatchMapper batches,FoodMappers.OrderLineMapper lines,
            FoodMappers.OrderComponentMapper components,FoodMappers.CoreOrderBindingMapper bindings,
            FoodMappers.CheckMapper checks,FoodMappers.OperationReceiptMapper receipts,
            FoodMappers.TableOccupancyMapper occupancies,FoodMappers.TableMapper tables,
            FoodMappers.OrderExceptionMapper orderExceptions,FoodMappers.KitchenTicketMapper tickets,
            FoodMappers.KitchenTaskMapper tasks,FoodMappers.KitchenEventMapper events,
            FoodMappers.ReturnMapper returns,FoodMappers.ReturnItemMapper returnItems,
            FoodMappers.SettlementMapper settlements,FoodMappers.SettlementItemMapper settlementItems,
            ObjectProvider<FoodBusinessOperationsMapper> operations,
            ObjectProvider<FoodIndustryOperationsMapper> industryOperations,
            ObjectProvider<DiningPostpayCheckout> postpay,ObjectProvider<IndustryStoreOrderPort> storeOrders,
            ObjectProvider<IndustryOrderPort> coreOrders,ObjectProvider<StoreCardQueryPort> stores,
            RequestIdempotencyPort idem,ObjectMapper json,FoodReturnAmendmentMapper amendments,
            FoodMappers.LineGiftMapper gifts,ai.neargo.shop.food.service.support.LinePortions portions,
            ObjectProvider<DiningOrderService> orders,ObjectProvider<StoreMoneyPort> storeMoney,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,Environment environment) {
        if (!FoodFeatures.of(environment).businessClose()) return FoodFeatures.disabled(BusinessCloseService.class);
        var facts=new BusinessDayFacts(days,runs,exceptions,batches,lines,bindings,checks,receipts,occupancies,tables,
                orderExceptions,tickets,tasks,events,returns,settlements,settlementItems,operations.getObject(),
                industryOperations.getObject(),
                new UnbilledBatchReceivable(lines,components,returns,returnItems,json),
                new IndustryBatchCollectionPortImpl(batches,lines,checks,receipts,settlements,settlementItems,
                        new UnbilledBatchReceivable(lines,components,returns,returnItems,json),json),
                postpay.getObject(),storeOrders::getIfUnique,coreOrders::getIfUnique,json)
                .withRefunds(new ReturnRefundRecords(amendments,json)).withGifts(gifts,portions);
        return new BusinessCloseServiceImpl(days,runs,balances,exceptions,adjustments,policies,facts,operations.getObject(),
                storeMoney::getObject,numbers -> stores.getObject().cards(numbers),
                ai.neargo.shop.food.service.support.ReleasingIdempotency.wrap(idem),json,manager)
                .withRecheck(new CarryRecheck(batches,new OrderRecoveryLease(batches,manager),orders::getObject,
                        Clock.systemUTC()));
    }
    @Bean @ConditionalOnMissingBean(ProductionConsumptionService.class)
    ProductionConsumptionService productionConsumptionService(FoodMappers.OperationReceiptMapper receipts,
            FoodMappers.OrderBatchMapper batches,
            FoodMappers.OrderLineMapper orderLines,FoodMappers.KitchenTicketMapper tickets,
            FoodMappers.KitchenTaskMapper tasks,FoodMappers.KitchenEventMapper events,
            FoodMappers.ConfigRevisionMapper revisions,ObjectProvider<StoreCardQueryPort> stores,ObjectProvider<InventoryProductionPort> inventory,
            ObjectMapper json,@Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new ProductionConsumptionServiceImpl(receipts,batches,orderLines,tickets,tasks,events,
                revisions,numbers -> stores.getObject().cards(numbers),
                new ai.neargo.shop.food.port.FoodProductionInventoryRouter(inventory::getIfUnique),json,manager);
    }
    @Bean @ConditionalOnMissingBean(KitchenReturnService.class)
    KitchenReturnService kitchenReturnService(FoodMappers.ReturnMapper returns,FoodMappers.ReturnItemMapper items,
            FoodMappers.OrderBatchMapper batches,FoodMappers.OrderLineMapper lines,
            FoodMappers.CoreLineAllocationMapper allocations,FoodMappers.ReturnActionMapper actions,
            KitchenTaskService kitchen,ObjectMapper json,@Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager,
            FoodMappers.KitchenTicketMapper tickets,FoodMappers.OrderComponentMapper components) {
        return new KitchenReturnServiceImpl(returns,items,batches,lines,allocations,actions,kitchen,json,manager,
                tickets,components,orderManager);
    }

    @Bean @ConditionalOnMissingBean(QueueService.class)
    QueueService queueService(FoodMappers.QueueTicketMapper tickets,FoodMappers.StorePolicyMapper policies,
            FoodMappers.OperationReceiptMapper actions,StoreOperationService operations,CheckService checks,
            ObjectProvider<StoreCardQueryPort> stores,RequestIdempotencyPort idem,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new QueueServiceImpl(tickets,policies,actions,operations,checks,numbers -> stores.getObject().cards(numbers),ai.neargo.shop.food.service.support.ReleasingIdempotency.wrap(idem),json,manager);
    }
    @Bean @ConditionalOnMissingBean(DiningPickupVerificationService.class)
    DiningPickupVerificationService diningPickupVerificationService(FoodMappers.OrderBatchMapper batches,
            FoodMappers.CoreOrderBindingMapper bindings,KitchenTaskService kitchen,
            ObjectProvider<IndustryFulfillmentPort> fulfillment,FoodMappers.OrderLineMapper lines,
            FoodMappers.OrderComponentMapper components,FoodMappers.ReturnItemMapper returns,
            ObjectProvider<UnpaidPickupServiceImpl> unpaid) {
        return new DiningPickupVerificationServiceImpl(batches,bindings,kitchen,fulfillment::getIfUnique,lines,components)
                .withUnpaid(unpaid.getIfAvailable()).withReturns(returns);
    }
}
