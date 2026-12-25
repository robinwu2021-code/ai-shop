package ai.neargo.shop.food.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.impl.BusinessReturnApprovalServiceImpl;
import ai.neargo.shop.food.service.DiningOrderAuthorityService;
import ai.neargo.shop.food.service.support.BatchStock;
import ai.neargo.shop.food.service.support.KitchenStops;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.PaidBatchRefunds;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import java.time.Clock;
import ai.neargo.shop.food.service.support.PaidReturnApproval;
import ai.neargo.shop.food.service.support.ReturnKitchenSettlement;
import ai.neargo.shop.food.service.support.ReturnRefundRecords;
import ai.neargo.shop.food.port.FoodAmendmentSourcePortImpl;
import ai.neargo.shop.food.port.IndustryBatchCollectionPortImpl;
import ai.neargo.shop.food.service.support.UnbilledBatchReceivable;
import ai.neargo.shop.food.service.support.UndeliveredReturns;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(after = FoodOperationsConfiguration.class)
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class FoodBusinessAmendmentConfiguration {
    @Bean
    IndustryAmendmentSourcePort foodAmendmentSource(
            ReturnMapper returns,
            ReturnItemMapper items,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            FoodReturnAmendmentMapper intents,
            ObjectMapper json) {
        return new FoodAmendmentSourcePortImpl(returns, items, batches, bindings, intents, json);
    }

    @Bean
    IndustryBatchCollectionPort foodBatchCollections(OrderBatchMapper batches, OrderLineMapper lines,
            CheckMapper checks, OperationReceiptMapper actions, SettlementMapper settlements,
            SettlementItemMapper settlementItems, OrderComponentMapper components, ReturnMapper returns,
            ReturnItemMapper returnItems, ObjectMapper json) {
        return new IndustryBatchCollectionPortImpl(batches, lines, checks, actions, settlements, settlementItems,
                new UnbilledBatchReceivable(lines, components, returns, returnItems, json), json);
    }

    @Bean
    ReturnRefundRecords returnRefundRecords(FoodReturnAmendmentMapper intents, ObjectMapper json) {
        return new ReturnRefundRecords(intents, json);
    }

    @Bean
    BatchStock batchStock(OrderBatchMapper batches, OrderLineMapper lines, ReturnMapper returns, ReturnItemMapper items,
            ReturnRefundRecords records, ObjectProvider<KitchenTaskService> kitchen,
            ObjectProvider<DiningOrderAuthorityService> plans, ObjectProvider<InventoryDemandPlanPort> inventory,
            ObjectMapper json) {
        return new BatchStock(batches, lines, returns, new KitchenStops(returns, items, records, json),
                kitchen::getObject, plans::getObject, inventory::getIfUnique, json, Clock.systemUTC());
    }

    @Bean
    PaidBatchRefunds paidBatchRefunds(OrderLineMapper lines, CoreOrderBindingMapper bindings,
            CoreLineAllocationMapper allocations, SettlementMapper settlements, SettlementItemMapper settlementItems,
            ReturnMapper returns, ObjectProvider<IndustryOrderRefundPort> refunds, ObjectMapper json,
            LinePortions portions) {
        return new PaidBatchRefunds(lines, bindings, allocations, settlements, settlementItems, returns,
                refunds::getObject, json).withPortions(portions);
    }

    @Bean
    PaidReturnApproval paidReturnApproval(FoodReturnAmendmentMapper intents, ReturnMapper returns,
            ReturnItemMapper items, OrderBatchMapper batches, ReturnActionMapper actions, KitchenTaskService kitchen,
            PaidBatchRefunds paid, ObjectProvider<IndustryOrderRefundPort> refunds, ObjectMapper json,
            KitchenTaskMapper tasks, KitchenEventMapper kitchenEvents,
            @Qualifier("foodOutboxPublisher") ObjectProvider<OutboxPublisher> outbox, BatchStock stock,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager) {
        return new PaidReturnApproval(intents, returns, items, batches,
                new ReturnKitchenSettlement(returns, items, batches, actions, kitchen, manager, orderManager), paid,
                refunds::getObject, json, manager, orderManager).withEvents(outbox.getIfAvailable()).withStock(stock)
                .withUndelivered(new UndeliveredReturns(returns, items, tasks, kitchenEvents, json));
    }

    @Bean
    BusinessReturnApprovalService businessReturnApproval(
            FoodReturnAmendmentMapper intents,
            ReturnMapper returns,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            CheckCartMapper carts,
            IndustryAmendmentSourcePort source,
            ObjectProvider<IndustryOrderAmendmentPort> owner,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager) {
        return new BusinessReturnApprovalServiceImpl(
                intents, returns, batches, bindings, carts, source, owner, json, manager, orderManager);
    }
}
