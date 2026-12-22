package ai.neargo.shop.food.config;

import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.mapper.FoodMappers.ActionLogMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.impl.BusinessReturnApprovalServiceImpl;
import ai.neargo.shop.food.service.support.PaidBatchRefunds;
import ai.neargo.shop.food.service.support.PaidReturnApproval;
import ai.neargo.shop.food.service.support.ReturnKitchenSettlement;
import ai.neargo.shop.food.service.support.ReturnRefundRecords;
import ai.neargo.shop.food.port.FoodAmendmentSourcePortImpl;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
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
    ReturnRefundRecords returnRefundRecords(FoodReturnAmendmentMapper intents, ObjectMapper json) {
        return new ReturnRefundRecords(intents, json);
    }

    @Bean
    PaidBatchRefunds paidBatchRefunds(OrderLineMapper lines, CoreOrderBindingMapper bindings,
            CoreLineAllocationMapper allocations, SettlementMapper settlements, SettlementItemMapper settlementItems,
            ReturnMapper returns, ObjectProvider<IndustryOrderRefundPort> refunds, ObjectMapper json) {
        return new PaidBatchRefunds(lines, bindings, allocations, settlements, settlementItems, returns,
                refunds::getObject, json);
    }

    @Bean
    PaidReturnApproval paidReturnApproval(FoodReturnAmendmentMapper intents, ReturnMapper returns,
            ReturnItemMapper items, OrderBatchMapper batches, ActionLogMapper actions, KitchenTaskService kitchen,
            PaidBatchRefunds paid, ObjectProvider<IndustryOrderRefundPort> refunds, ObjectMapper json,
            @Qualifier("foodOutboxPublisher") ObjectProvider<OutboxPublisher> outbox,
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        return new PaidReturnApproval(intents, returns, items, batches,
                new ReturnKitchenSettlement(returns, items, batches, actions, kitchen, manager), paid,
                refunds::getObject, json, manager).withEvents(outbox.getIfAvailable());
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
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        return new BusinessReturnApprovalServiceImpl(
                intents, returns, batches, bindings, carts, source, owner, json, manager);
    }
}
