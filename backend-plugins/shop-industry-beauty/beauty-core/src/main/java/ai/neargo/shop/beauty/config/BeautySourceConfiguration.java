package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.policy.ServiceExecutionStockIntentSchemaVerifier;
import ai.neargo.shop.beauty.service.impl.ServiceTaskStockPreparationCoordinator;
import ai.neargo.shop.beauty.service.impl.ServiceTaskPreparationServiceImpl;
import ai.neargo.shop.beauty.service.ServiceTaskPreparationService;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.ServiceExecutionPreparationPort;
import ai.neargo.shop.beauty.job.BeautyStoreOrderEventConsumer;
import ai.neargo.shop.beauty.job.BeautyStoreSaleRecoveryJob;
import ai.neargo.shop.beauty.job.ServiceExecutionRecoveryJob;
import ai.neargo.job.api.JobDeclaration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import ai.neargo.shop.beauty.policy.ServiceExecutionSchemaVerifier;
import ai.neargo.shop.beauty.port.ServiceExecutionSourcePortImpl;
import ai.neargo.shop.beauty.service.impl.ServiceExecutionFenceCoordinator;
import ai.neargo.shop.beauty.service.impl.ServiceTaskExecutionServiceImpl;
import ai.neargo.shop.beauty.service.ServiceTaskExecutionService;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.trade.ServiceExecutionPort;
import javax.sql.DataSource;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.ServiceSourceBinding;
import ai.neargo.shop.beauty.service.impl.ServiceSourceObservation;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionQuery;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.beauty.service.impl.TaskTradeAdmission;
import ai.neargo.shop.beauty.service.impl.WorkOrderBillServiceImpl;
import ai.neargo.shop.beauty.service.impl.WorkOrderPreparation;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import ai.neargo.shop.spi.trade.CheckoutPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.StoreOrderCollectionPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/**
 * Local source orchestration keeps shared checkout ownership and current consumer authority
 * separate.
 */
@Configuration(proxyBeanMethods = false)
@org.springframework.context.annotation.Import(BeautyServiceDefinitionsConfiguration.class)
@ConditionalOnBeautyEnabled
public class BeautySourceConfiguration {
    @Bean
    ServiceExecutionSchemaVerifier beautyServiceExecutionSchemaVerifier(
            // 执行围栏在行业库：在行业句柄上核对（原来误用交易句柄，B-5d）
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource source) {
        return new ServiceExecutionSchemaVerifier(source);
    }

    @Bean
    ServiceExecutionAccess serviceExecutionAccess(ObjectProvider<PersonnelOperatorFactsPort> personnel,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ServiceExecutionAccess(personnel, clock);
    }

    @Bean
    ServiceExecutionFenceCoordinator serviceExecutionFenceCoordinator(ServiceExecutionSchemaVerifier schema,
            BeautyMappers.ServiceExecutionFenceMapper fences, BeautyMappers.SourceObservationMapper observations,
            BeautyMappers.SourceAllocationGuardMapper guards, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings, ObjectMapper json,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ServiceExecutionFenceCoordinator(schema, fences, observations, guards, orders, tasks,
                submissions, bindings, json, clock);
    }

    @Bean
    ServiceTaskExecutionServiceImpl serviceTaskExecutionServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionQuery query,
            ServiceExecutionAccess access,
            ServiceExecutionSchemaVerifier schema,
            BeautyMappers.SourceObservationMapper observations,
            BeautyMappers.SourceAllocationGuardMapper guards,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceExecutionFenceMapper fences,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.GuestClaimReceiptMapper claims,
            ObjectProvider<ServiceExecutionPort> owner,
            ObjectProvider<ServiceTaskStockPreparationCoordinator> stock,
            @Qualifier("beautyReceptionClock") Clock clock) {
        var service =
                new ServiceTaskExecutionServiceImpl(
                        db,
                        query,
                        access,
                        schema,
                        observations,
                        guards,
                        orders,
                        tasks,
                        bindings,
                        fences,
                        submissions,
                        claims,
                        owner,
                        clock);
        service.setStockObservationProvider(stock);
        return service;
    }

    @Bean
    ServiceExecutionStockIntentSchemaVerifier beautyStockIntentSchema(
            // 库存意向在行业库（TDD §2.6 第 11 项）：在行业句柄上核对
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource source) {
        return new ServiceExecutionStockIntentSchemaVerifier(source);
    }

    @Bean
    ServiceTaskStockPreparationCoordinator beautyStockPreparation(
            AppointmentPersistence db,
            BeautyMappers.ServiceExecutionStockIntentMapper rows,
            BeautyMappers.ServiceSubmissionMapper submissions,
            ServiceExecutionStockIntentSchemaVerifier schema,
            ServiceExecutionAccess access,
            ObjectProvider<ServiceTaskExecutionServiceImpl> quantity,
            ObjectProvider<ServiceExecutionPreparationPort> bridge,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ServiceTaskStockPreparationCoordinator(
                db, rows, submissions, schema, access, quantity, bridge, clock);
    }

    /** 开工、暂停、完成步骤、完工、关单（TDD-美业服务执行开工完工）。 */
    @Bean
    ai.neargo.shop.beauty.service.ServiceTaskWorkflowService beautyTaskWorkflowService(
            AppointmentPersistence db,
            ServiceExecutionAccess execution,
            ai.neargo.shop.beauty.policy.AppointmentAccess access,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceStepMapper steps,
            BeautyMappers.ServiceParticipationMapper participations,
            BeautyMappers.ServiceExecutionFenceMapper fences,
            ai.neargo.shop.beauty.service.impl.WorkOrderQuery query,
            TaskTradeAdmission admission,
            StoreSaleCheckout checkout,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ai.neargo.shop.beauty.service.impl.ServiceTaskWorkflowServiceImpl(db, execution, access, orders,
                tasks, steps, participations, fences, query, admission, checkout, clock);
    }

    /** 任务当前绑定的交易准入：开工闸门与开工准备按它分流（TDD-美业结账改走零售门店订单 规则 5）。 */
    @Bean
    TaskTradeAdmission taskTradeAdmission(
            AppointmentPersistence db,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceSubmissionMapper submissions) {
        return new TaskTradeAdmission(db, tasks, bindings, submissions);
    }

    @Bean
    ServiceTaskPreparationService beautyTaskPreparationService(ServiceTaskExecutionService quantity,
            ServiceTaskStockPreparationCoordinator stock, TaskTradeAdmission admission) {
        return new ServiceTaskPreparationServiceImpl(quantity, stock, admission);
    }

    @Bean
    ServiceExecutionSourcePortImpl serviceExecutionSourcePort(ServiceTaskExecutionService service) {
        return new ServiceExecutionSourcePortImpl(service);
    }

    @Bean
    ServiceSourceObservation serviceSourceObservation(
            BeautyMappers.SourceObservationMapper rows,
            ObjectProvider<CheckoutPort> checkout,
            ObjectProvider<ManualServiceAdmissionPort> manual,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            ObjectMapper json,
            @Qualifier("beautyReceptionClock") Clock clock,
            ServiceExecutionFenceCoordinator executionFences) {
        return new ServiceSourceObservation(rows, checkout, manual, manager, json, clock, executionFences);
    }

    @Bean
    ServiceSubmissionAccess serviceSubmissionAccess(
            AppointmentAccess appointments,
            ReceptionIdentity identity,
            BeautyMappers.GuestClaimReceiptMapper receipts,
            ObjectProvider<MerchantOperatorAccessPort> operators) {
        return new ServiceSubmissionAccess(appointments, identity, receipts, operators);
    }

    @Bean
    ServiceSubmissionQuery serviceSubmissionQuery(
            AppointmentPersistence db,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.WorkOrderMapper contexts,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ReceptionOperationMapper receptions,
            BeautyMappers.ServiceSubmissionMapper submissions,
            ai.neargo.shop.beauty.service.impl.ServiceDefinitions definitions) {
        return new ServiceSubmissionQuery(
                db, orders, contexts, tasks, receptions, submissions, definitions);
    }

    @Bean
    ServiceSourceBinding serviceSourceBinding(
            AppointmentPersistence db,
            ServiceSubmissionQuery query,
            BeautyMappers.SourceObservationMapper observations,
            BeautyMappers.SourceAllocationGuardMapper guards,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            @Qualifier("beautyReceptionClock") Clock clock,
            ServiceExecutionFenceCoordinator executionFences) {
        return new ServiceSourceBinding(
                db, query, observations, guards, orders, tasks, submissions, bindings, clock, executionFences);
    }

    /**
     * 送审即建零售门店销售单（TDD-美业结账改走零售门店订单 S3）。零售门店订单、商品门店价、主体市场都是宿主的端口：
     * 嵌入部署直接用宿主的 bean；独立部署的远程门店订单客户端可后补（TDD 模块设计「可后补」一行）。
     */
    @Bean
    StoreSaleCheckout storeSaleCheckout(
            AppointmentPersistence db,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.SourceAllocationGuardMapper guards,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            ObjectProvider<ServiceProductFactsPort> products,
            ObjectProvider<MerchantQueryPort> merchants,
            ObjectProvider<MarketPort> markets,
            ObjectProvider<StoreOrderCollectionPort> collections,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new StoreSaleCheckout(db, query, orders, tasks, submissions, bindings, guards, storeOrders, products,
                merchants, markets, collections, clock);
    }

    /** 零售门店订单已付、取消、退款 → 送审行与任务（S4）；提交后通知型，恢复任务兜底。 */
    @Bean
    @ConditionalOnMissingBean(BeautyStoreOrderEventConsumer.class)
    BeautyStoreOrderEventConsumer beautyStoreOrderEventConsumer(StoreSaleCheckout storeSaleCheckout, ObjectMapper json) {
        return new BeautyStoreOrderEventConsumer(storeSaleCheckout, json);
    }

    @Bean(name = "beautyStoreSaleRecoveryJob")
    @Profile("api")
    @ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
    BeautyStoreSaleRecoveryJob beautyStoreSaleRecoveryJob(StoreSaleCheckout storeSaleCheckout) {
        return new BeautyStoreSaleRecoveryJob(storeSaleCheckout);
    }

    @Bean(name = "beautyStoreSaleRecoveryDeclaration")
    @Profile("api")
    @ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
    JobDeclaration beautyStoreSaleRecoveryDeclaration() {
        return new JobDeclaration("beauty-store-sale-recovery", "美业门店订单送审恢复",
                "建单结果不明的同号重调、取消中的再取消、待付单定时向零售刷新", "beauty-core",
                "*/30 * * * * *", true, 120, 120, true, false);
    }

    @Bean
    ServiceSubmissionServiceImpl serviceSubmissionServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            ObjectProvider<CheckoutPort> checkout,
            ObjectProvider<ManualServiceAdmissionPort> manual,
            @Qualifier("beautyReceptionClock") Clock clock,
            ServiceSourceObservation observations,
            ServiceSourceBinding binding,
            WorkOrderPreparation preparation,
            BeautyMappers.TradeBindingMapper bindings,
            StoreSaleCheckout storeSaleCheckout) {
        return new ServiceSubmissionServiceImpl(
                db,
                access,
                query,
                orders,
                tasks,
                submissions,
                bindings,
                checkout,
                clock,
                observations,
                binding,
                preparation,
                manual,
                storeSaleCheckout);
    }

    @Bean
    WorkOrderBillServiceImpl workOrderBillServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            ObjectProvider<CheckoutPort> checkout,
            ObjectProvider<ManualServiceAdmissionPort> manual,
            ServiceSourceObservation observations,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier("beautyReceptionClock") Clock clock,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            BeautyMappers.SourceAllocationGuardMapper guards,
            StoreSaleCheckout storeSaleCheckout) {
        return new WorkOrderBillServiceImpl(
                db,
                access,
                query,
                orders,
                tasks,
                submissions,
                bindings,
                checkout,
                observations,
                manager,
                clock,
                manual,
                storeOrders,
                guards,
                storeSaleCheckout);
    }

    @Bean(name = "beautyServiceExecutionRecoveryJob")
    @Profile("api")
    @ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
    ServiceExecutionRecoveryJob beautyServiceExecutionRecoveryJob(ServiceTaskExecutionService service) {
        return new ServiceExecutionRecoveryJob(service);
    }

    @Bean(name = "beautyServiceExecutionRecoveryDeclaration")
    @Profile("api")
    @ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
    JobDeclaration beautyServiceExecutionRecoveryDeclaration() {
        return new JobDeclaration("beauty-service-execution-recovery", "美业执行凭证恢复",
                "核对原数量授权，不重放员工操作", "beauty-core",
                "0 * * * * *", true, 120, 120, true, true);
    }
}
