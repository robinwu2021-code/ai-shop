package ai.neargo.shop.food.config;

import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.mapper.FoodMappers.FeeSourceBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.service.CheckGiftService;
import ai.neargo.shop.food.service.CheckRegroupService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.shop.food.service.impl.CheckGiftServiceImpl;
import ai.neargo.shop.food.service.impl.CheckRegroupServiceImpl;
import ai.neargo.shop.food.service.support.CheckSettlementState;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.GiftCosts;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.ServiceFormMapper;
import ai.neargo.shop.food.service.BusinessOperationsService;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.CheckCollaborationService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningReturnService;
import ai.neargo.shop.food.service.FoodFeeSourceService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.QueueNotificationService;
import ai.neargo.shop.food.service.QueueService;
import ai.neargo.shop.food.service.ReservationPreorderService;
import ai.neargo.shop.food.service.ReservationService;
import ai.neargo.shop.food.service.ScheduledDiningDispatchService;
import ai.neargo.shop.food.service.ServiceFormService;
import ai.neargo.shop.food.lifecycle.ServiceSlotLifecycle;
import ai.neargo.shop.food.service.ServiceSlotService;
import ai.neargo.shop.food.service.impl.BusinessOperationsServiceImpl;
import ai.neargo.shop.food.service.impl.CheckBusinessGuardServiceImpl;
import ai.neargo.shop.food.service.impl.CheckCollaborationServiceImpl;
import ai.neargo.shop.food.service.impl.FoodFeeSourceServiceImpl;
import ai.neargo.shop.food.service.impl.QueueNotificationServiceImpl;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationPreorderMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.DiningPricingService;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.ReservationPreorderDispatch;
import ai.neargo.shop.food.service.support.ReservationPreorderLifecycle;
import ai.neargo.shop.food.service.impl.ReservationPreorderServiceImpl;
import ai.neargo.shop.food.service.impl.ScheduledDiningDispatchServiceImpl;
import ai.neargo.shop.food.service.impl.ServiceFormServiceImpl;
import ai.neargo.shop.food.service.impl.ServiceSlotServiceImpl;
import ai.neargo.shop.food.spi.QueueNotificationPort;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

import javax.sql.DataSource;

@AutoConfiguration(afterName = "ai.neargo.shop.food.config.FoodAutoConfiguration")
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class FoodBusinessOperationsConfiguration {
    @Bean
    @ConditionalOnMissingBean(FoodBusinessOperationsMapper.class)
    FoodBusinessOperationsMapper foodBusinessOperationsMapper(
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource industry,
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource trade,
            @Qualifier("dataSource") DataSource main, Environment environment) {
        return new FoodBusinessOperationsMapper(industry, trade, main, FoodFeatures.of(environment));
    }

    /** 业务操作里只碰行业库的部分（交接、责任、定时出品、门店策略、桌台、堂食权益）。 */
    @Bean
    @ConditionalOnMissingBean(FoodIndustryOperationsMapper.class)
    FoodIndustryOperationsMapper foodIndustryOperationsMapper(
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource source) {
        return new FoodIndustryOperationsMapper(source);
    }

    @Bean
    @ConditionalOnMissingBean(CheckBusinessGuardService.class)
    CheckBusinessGuardService checkBusinessGuardService(FoodBusinessOperationsMapper mapper) {
        return new CheckBusinessGuardServiceImpl(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(CheckCollaborationService.class)
    CheckCollaborationService checkCollaborationService(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            CheckBusinessGuardService guard,
            RequestIdempotencyPort idem,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new CheckCollaborationServiceImpl(mapper, industry, guard, ReleasingIdempotency.wrap(idem), json, manager);
    }

    @Bean
    @ConditionalOnMissingBean(CheckGiftService.class)
    CheckGiftService checkGiftService(DiningPostpayCheckout checkout, LinePortions portions, LineGiftMapper gifts,
            OperationReceiptMapper receipts, FoodBusinessOperationsMapper mapper, CheckBusinessGuardService guard,
            CheckMapper checks, @Qualifier("foodOutboxPublisher") ObjectProvider<OutboxPublisher> publisher,
            ObjectProvider<ManagerGrantPort> grants, ObjectProvider<GoodsCatalogQueryPort> goods,
            OrderLineMapper lines, KitchenTaskMapper tasks, KitchenEventMapper events,
            ObjectProvider<ProductionConsumptionService> consumption, TableOccupancyMapper occupancies,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new CheckGiftServiceImpl(checkout, portions, gifts, occupancies, receipts, mapper, guard,
                new CheckSettlementState(checks).withEvents(publisher.getIfAvailable(), manager),
                grants::getIfUnique, goods::getIfAvailable,
                new GiftCosts(lines, tasks, events, consumption::getIfAvailable), json, Clock.systemUTC(), manager);
    }

    @Bean
    @ConditionalOnMissingBean(CheckRegroupService.class)
    CheckRegroupService checkRegroupService(DiningPostpayCheckout checkout, LinePortions portions, CheckMapper checks,
            OrderLineMapper lines, OperationReceiptMapper receipts, FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry, CheckBusinessGuardService guard,
            @Qualifier("foodOutboxPublisher") ObjectProvider<OutboxPublisher> publisher,
            ObjectProvider<DiningSessionService> sessions, ObjectProvider<CheckCartService> carts,
            ObjectProvider<TableOccupancyOperations> tables, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new CheckRegroupServiceImpl(checkout, portions, checks, lines, receipts, mapper, industry, guard,
                new CheckSettlementState(checks).withEvents(publisher.getIfAvailable(), manager),
                new CheckRegroupServiceImpl.Parties(sessions::getIfAvailable, carts::getIfAvailable,
                        tables::getIfAvailable), json, Clock.systemUTC(), manager);
    }

    @Bean
    @ConditionalOnMissingBean(ReservationPreorderService.class)
    ReservationPreorderService reservationPreorderService(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            RequestIdempotencyPort idem,
            CheckCartService carts,
            DiningOrderService orders,
            ObjectMapper json,
            Environment environment) {
        if (!FoodFeatures.of(environment).reservationPreorders()) {
            return FoodFeatures.disabled(ReservationPreorderService.class);
        }
        return new ReservationPreorderServiceImpl(
                mapper, industry, manager, ReleasingIdempotency.wrap(idem), carts, orders, json, Clock.systemUTC());
    }

    /** 客人到店开台后自动送厨；预点菜没打开时没有这个 bean，任务跳过这一步。 */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(name = "shop.food.reservation-preorders.enabled", havingValue = "true")
    ReservationPreorderDispatch reservationPreorderDispatch(
            ReservationPreorderMapper rows,
            ReservationMapper reservations,
            FoodBusinessOperationsMapper batches,
            ReservationPreorderService preorders,
            DiningPricingService pricing,
            OrderExceptionRecords exceptions,
            ObjectMapper json) {
        return new ReservationPreorderDispatch(
                rows, reservations, batches, preorders, pricing, exceptions, json, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnMissingBean(ServiceSlotService.class)
    ServiceSlotServiceImpl serviceSlotService(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            RequestIdempotencyPort idem,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager) {
        return new ServiceSlotServiceImpl(mapper, industry, idem, Clock.systemUTC(), json, industryManager);
    }

    @Bean
    @ConditionalOnMissingBean(BusinessOperationsService.class)
    BusinessOperationsService businessOperationsService(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager,
            RequestIdempotencyPort idem,
            ObjectMapper json,
            DiningOrderService orders,
            DiningReturnService returns,
            QueueService queues) {
        return new BusinessOperationsServiceImpl(
                mapper, industry, manager, industryManager, ReleasingIdempotency.wrap(idem), json, orders, returns, queues);
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledDiningDispatchService.class)
    ScheduledDiningDispatchService scheduledDiningDispatchService(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            KitchenTaskService kitchen,
            ObjectProvider<FoodPrintService> prints) {
        return new ScheduledDiningDispatchServiceImpl(
                mapper, industry, manager, kitchen, prints::getIfAvailable, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnMissingBean(ReservationPreorderLifecycle.class)
    ReservationPreorderLifecycle reservationPreorderLifecycle(
            FoodBusinessOperationsMapper mapper, ServiceSlotLifecycle slots) {
        return new ReservationPreorderLifecycle(mapper, slots);
    }

    @Bean
    @ConditionalOnMissingBean(QueueNotificationService.class)
    QueueNotificationServiceImpl queueNotificationService(
            FoodBusinessOperationsMapper mapper,
            @Qualifier("transactionManager") PlatformTransactionManager manager,
            ObjectProvider<QueueNotificationPort> provider) {
        return new QueueNotificationServiceImpl(
                mapper, manager, provider::getIfAvailable, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnMissingBean(FoodFeeSourceService.class)
    FoodFeeSourceServiceImpl foodFeeSourceService(
            FoodBusinessOperationsMapper mapper, FeeSourceBindingMapper bindings, CheckMapper checks,
            StoreOperationService policies, ObjectProvider<IndustryTableFeePort> tableFees, Environment environment,
            ObjectMapper json) {
        return new FoodFeeSourceServiceImpl(mapper, bindings, checks, policies, tableFees::getIfUnique,
                FoodFeatures.of(environment), json);
    }

    @Bean
    @ConditionalOnMissingBean(ServiceFormMapper.class)
    ServiceFormMapper serviceFormMapper(@Qualifier("dataSource") DataSource source,
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource orders) {
        return new ServiceFormMapper(source, orders);
    }

    @Bean
    @ConditionalOnMissingBean(ServiceFormService.class)
    @ConditionalOnProperty(name = "shop.food.service-forms.enabled", havingValue = "false", matchIfMissing = true)
    ServiceFormService disabledServiceFormService() {
        return FoodFeatures.disabled(ServiceFormService.class);
    }

    @Bean
    @ConditionalOnMissingBean(ServiceFormService.class)
    @ConditionalOnProperty(name = "shop.food.service-forms.enabled", havingValue = "true")
    ServiceFormServiceImpl serviceFormService(
            ServiceFormMapper mapper,
            FoodBusinessOperationsMapper operations,
            FoodIndustryOperationsMapper industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            ServiceSlotService slots,
            ServiceSlotLifecycle capacity,
            ObjectProvider<ReservationService> reservations,
            ObjectProvider<StoreCardQueryPort> stores,
            ObjectMapper json) {
        return new ServiceFormServiceImpl(
                mapper,
                operations,
                industry,
                manager,
                slots,
                capacity,
                reservations::getObject,
                numbers -> stores.getObject().cards(numbers),
                json,
                Clock.systemUTC());
    }
}
