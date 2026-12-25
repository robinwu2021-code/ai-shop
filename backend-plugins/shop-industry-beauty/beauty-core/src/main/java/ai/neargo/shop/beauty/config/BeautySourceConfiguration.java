package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.service.impl.CustomerCheckout;
import ai.neargo.shop.beauty.service.impl.DisplayNames;
import ai.neargo.shop.beauty.service.impl.ItemProposalServiceImpl;
import ai.neargo.shop.beauty.service.impl.ItemProposals;
import ai.neargo.shop.beauty.service.impl.RedoAppointments;
import ai.neargo.shop.beauty.service.impl.StaffDirectoryServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreCapabilities;
import ai.neargo.shop.beauty.service.impl.WorkOrderItemServiceImpl;
import ai.neargo.shop.beauty.service.impl.WorkOrderVisitors;
import ai.neargo.shop.beauty.service.StaffDirectoryService;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.beauty.job.BeautyStoreOrderEventConsumer;
import ai.neargo.shop.beauty.job.BeautyStoreSaleRecoveryJob;
import ai.neargo.job.api.JobDeclaration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.policy.RsvPlatformJoin;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.CustomerAllergyStore;
import ai.neargo.shop.beauty.policy.GuestRegistrationStore;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.port.BeautyPricingSourceFactsPort;
import ai.neargo.shop.beauty.service.DayOverviewService;
import ai.neargo.shop.beauty.service.ScheduleBoardService;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.beauty.service.ServiceHistoryService;
import ai.neargo.shop.beauty.service.StaleAppointmentService;
import ai.neargo.shop.beauty.service.StoreAuditService;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.beauty.service.impl.AppointmentBoardReader;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.BeautyAudit;
import ai.neargo.shop.beauty.service.impl.BeautyNoticeScan;
import ai.neargo.shop.beauty.service.impl.BeautyNotices;
import ai.neargo.shop.beauty.service.impl.OverrunReader;
import ai.neargo.shop.beauty.service.impl.CheckoutBenefits;
import ai.neargo.shop.beauty.service.impl.CustomerAllergyServiceImpl;
import ai.neargo.shop.beauty.service.impl.DayOverviewServiceImpl;
import ai.neargo.shop.beauty.service.impl.ScheduleBoardServiceImpl;
import ai.neargo.shop.beauty.service.impl.ScheduleExceptionServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceAftersaleServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceHistoryServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionQuery;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionServiceImpl;
import ai.neargo.shop.beauty.service.impl.PricedCheckout;
import ai.neargo.shop.beauty.service.impl.StaleAppointmentServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreAuditServiceImpl;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.beauty.service.impl.StoreSaleCheckout;
import ai.neargo.shop.beauty.service.impl.TradeExceptionServiceImpl;
import ai.neargo.shop.beauty.service.impl.TaskTradeAdmission;
import ai.neargo.shop.beauty.service.impl.WorkOrderBillServiceImpl;
import ai.neargo.shop.beauty.service.impl.WorkOrderPreparation;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import ai.neargo.shop.spi.product.StoreGoodsQuotePort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.media.MediaStore;
import ai.neargo.shop.spi.approval.LightApprovalPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryTerminalRefundPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.StoreOrderCollectionPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantStaffPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/** 美业的结账、开工与账单：交易只走零售门店订单（TDD-美业结账改走零售门店订单）。 */
@Configuration(proxyBeanMethods = false)
@org.springframework.context.annotation.Import({BeautyServiceDefinitionsConfiguration.class,
        BeautyNoticeJobConfiguration.class})
@ConditionalOnBeautyEnabled
public class BeautySourceConfiguration {
    @Bean
    ServiceExecutionAccess serviceExecutionAccess(ObjectProvider<PersonnelOperatorFactsPort> personnel,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ServiceExecutionAccess(personnel, clock);
    }

    @Bean
    OverrunReader overrunReader(AppointmentPersistence db, BookingMappers.ResourceMapper resources,
            BookingMappers.UnitMapper units, BookingMappers.SegmentMapper segments) {
        return new OverrunReader(db, resources, units, segments);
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
            ai.neargo.shop.beauty.service.impl.WorkOrderQuery query,
            TaskTradeAdmission admission,
            StoreSaleCheckout checkout,
            BookingMappers.ResourceMapper resources,
            ObjectProvider<ai.neargo.shop.spi.personnel.PersonnelFactsPort> personnel, OverrunReader overruns,
            BeautyNotices notices, DisplayNames displayNames,
            RedoAppointments redos, CustomerAllergyServiceImpl allergies,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ai.neargo.shop.beauty.service.impl.ServiceTaskWorkflowServiceImpl(db, execution, access, orders,
                tasks, steps, participations, query, admission, checkout,
                new ai.neargo.shop.beauty.service.impl.TaskReassignment(db, access, orders, tasks, resources, personnel,
                        clock), overruns, notices, personnel, displayNames, redos, allergies, clock);
    }

    /** 房间、每周班表、技师技能的维护（TDD-美业加项撤单与排班维护）。 */
    @Bean
    ai.neargo.shop.beauty.service.StoreResourceService storeResourceService(
            AppointmentPersistence db,
            BookingMappers.ResourceMapper resources,
            BookingMappers.ScheduleRuleMapper rules,
            BookingMappers.PersonnelSkillMapper skills,
            BookingMappers.BucketMapper buckets,
            BookingMappers.UnitMapper units,
            BookingMappers.SegmentMapper segments,
            ObjectProvider<ai.neargo.shop.spi.personnel.PersonnelFactsPort> personnel,
            ai.neargo.shop.beauty.service.impl.ServiceDefinitions definitions,
            StorePrices prices,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ai.neargo.shop.beauty.service.impl.StoreResourceServiceImpl(db, resources, rules, skills, buckets,
                units, segments, personnel, definitions, prices, clock);
    }

    /** 全店排程（TDD-美业全店排程与超时）。 */
    @Bean
    ScheduleBoardService scheduleBoardService(AppointmentPersistence db, AppointmentAccess access,
            ServiceExecutionAccess execution,
            BookingMappers.ResourceMapper resources, BookingMappers.ScheduleRuleMapper rules,
            BookingMappers.UnitMapper units, BookingMappers.SegmentMapper segments, StorePrices prices,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ScheduleBoardServiceImpl(db, access, execution, resources, rules, units, segments, prices, clock);
    }

    /** 本店技师简表（TDD-美业核心流程补齐）。 */
    @Bean
    StaffDirectoryService staffDirectoryService(AppointmentPersistence db, AppointmentAccess access,
            BookingMappers.ResourceMapper resources, BookingMappers.PersonnelSkillMapper skills,
            BeautyMappers.ServiceParticipationMapper participations,
            ObjectProvider<ai.neargo.shop.spi.personnel.PersonnelFactsPort> personnel, DisplayNames names,
            ai.neargo.shop.beauty.service.impl.AppointmentMatching matching,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new StaffDirectoryServiceImpl(db, access, matching, resources, skills, participations, personnel, names, clock);
    }

    /** 当日概览（TDD-美业当日概览与服务历史）。 */
    @Bean
    DayOverviewService dayOverviewService(AppointmentPersistence db, AppointmentAccess access, StorePrices prices,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new DayOverviewServiceImpl(db, access, prices, clock);
    }

    /** 隔天没收尾的预约（TDD-美业隔天没收尾的单）。 */
    @Bean
    StaleAppointmentService staleAppointmentService(AppointmentPersistence db, AppointmentAccess access,
            AppointmentBoardReader board, StorePrices prices, @Qualifier("beautyReceptionClock") Clock clock) {
        return new StaleAppointmentServiceImpl(db, access, board, prices, clock);
    }

    /** 顾客的过敏提醒（TDD-美业过敏提醒）。 */
    @Bean
    CustomerAllergyServiceImpl customerAllergyServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            ReceptionIdentity identities, ServiceExecutionAccess execution, CustomerAllergyStore allergies,
            BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            ObjectProvider<MerchantQueryPort> merchants) {
        return new CustomerAllergyServiceImpl(db, access, identities, execution, allergies, orders, tasks, merchants);
    }

    /** 会员与顾客本人的服务历史（TDD-美业当日概览与服务历史）。 */
    @Bean
    ServiceHistoryService serviceHistoryService(AppointmentPersistence db, AppointmentAccess access,
            ReceptionIdentity identities, GuestRegistrationStore guests,
            BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceParticipationMapper participations,
            BeautyMappers.ServiceSubmissionMapper submissions, StoreSaleCheckout checkout) {
        return new ServiceHistoryServiceImpl(db, access, identities, guests, orders, tasks, participations,
                submissions, checkout);
    }

    /** 店里能查本店的操作记录（TDD-店内操作记录查询）。 */
    @Bean
    StoreAuditService storeAuditService(ObjectProvider<AuditLogPort> audits, AppointmentAccess access,
            ObjectProvider<MerchantQueryPort> merchants, ObjectProvider<MerchantStaffPort> staff, DisplayNames names,
            ObjectMapper json, @Qualifier("beautyReceptionClock") Clock clock) {
        return new StoreAuditServiceImpl(new BeautyAudit(audits, json), access, merchants, staff, names, json, clock);
    }

    /** 请假、停约与受影响的预约（TDD-美业请假与停用技师）。 */
    @Bean
    ScheduleExceptionService scheduleExceptionService(AppointmentPersistence db, AppointmentAccess access,
            StoreResourceService schedules, BookingMappers.ScheduleRuleMapper rules,
            BookingMappers.ResourceMapper resources, BookingMappers.UnitMapper units,
            OverrunReader overruns, ObjectProvider<StaffEmploymentFactsPort> platform,
            StorePrices prices, BeautyNotices notices, @Qualifier("beautyReceptionClock") Clock clock) {
        return new ScheduleExceptionServiceImpl(db, access, schedules, rules, resources, units, overruns,
                new RsvPlatformJoin(platform::getObject), prices, notices, clock);
    }

    /** 到店后加项、撤单撤项（TDD-美业加项撤单与排班维护）。 */
    @Bean
    WorkOrderItemServiceImpl workOrderItemService(
            AppointmentPersistence db,
            AppointmentAccess access,
            ai.neargo.shop.beauty.service.impl.AppointmentMatching matching,
            ai.neargo.shop.beauty.service.impl.AppointmentCoordinator coordinator,
            WorkOrderPreparation preparation,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.TradeBindingMapper bindings,
            StoreSaleCheckout checkout,
            ai.neargo.shop.beauty.service.impl.WorkOrderQuery query,
            StorePrices prices,
            BeautyNotices notices,
            ItemProposals proposals,
            StoreCapabilities capabilities,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new WorkOrderItemServiceImpl(db, access, matching, coordinator, preparation, orders, tasks, bindings,
                checkout, query, prices, notices, proposals, capabilities, clock);
    }

    @Bean
    ItemProposals itemProposals(AppointmentPersistence db, BeautyMappers.ItemProposalMapper rows, DisplayNames names,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ItemProposals(db, rows, names, clock);
    }

    /** 中途加项由顾客确认（TDD-美业顾客自助付款与加项确认 §2.6）。 */
    @Bean
    ItemProposalServiceImpl itemProposalService(AppointmentPersistence db, AppointmentAccess access,
            BeautyMappers.WorkOrderMapper orders, WorkOrderVisitors visitors, WorkOrderItemServiceImpl items,
            ItemProposals proposals, StoreCapabilities capabilities, StorePrices prices, BeautyNotices notices) {
        return new ItemProposalServiceImpl(db, access, orders, visitors, items, proposals, capabilities, prices,
                notices);
    }

    /** 任务当前绑定的零售门店订单送审：开工闸门按它们付清没有放行（TDD-美业结账改走零售门店订单 规则 5）。 */
    @Bean
    TaskTradeAdmission taskTradeAdmission(
            BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceSubmissionMapper submissions) {
        return new TaskTradeAdmission(bindings, submissions);
    }

    @Bean
    ServiceSubmissionAccess serviceSubmissionAccess(
            AppointmentAccess appointments,
            ReceptionIdentity identity,
            ObjectProvider<MerchantOperatorAccessPort> operators) {
        return new ServiceSubmissionAccess(appointments, identity, operators);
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
    StorePrices storePrices(
            ObjectProvider<ServiceProductFactsPort> products,
            ObjectProvider<StoreGoodsQuotePort> goods,
            ObjectProvider<MerchantQueryPort> merchants,
            ObjectProvider<MarketPort> markets) {
        return new StorePrices(products, goods, merchants, markets);
    }

    /** 启用了定价配置的门店：试算、按试算建单、记履约（TDD-美业接零售试算与记履约）。 */
    @Bean
    PricedCheckout pricedCheckout(
            AppointmentPersistence db,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            StorePrices prices,
            ObjectProvider<PricingCheckoutPort> pricing,
            ObjectProvider<IndustryOrderPort> industryOrders,
            ObjectProvider<IndustryFulfillmentPort> fulfillments, RedoAppointments redos) {
        return new PricedCheckout(db, orders, tasks, submissions, bindings, prices, pricing, industryOrders,
                fulfillments, redos);
    }

    /** 向零售登记的定价来源；零售收集所有行业的来源 bean。 */
    @Bean
    BeautyPricingSourceFactsPort beautyPricingSourceFactsPort(PricedCheckout checkout) {
        return new BeautyPricingSourceFactsPort(checkout);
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
            StorePrices prices,
            PricedCheckout priced,
            ObjectProvider<StoreOrderCollectionPort> collections,
            ObjectProvider<IndustryOrderRefundPort> refunds,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new StoreSaleCheckout(db, query, orders, tasks, submissions, bindings, guards, storeOrders, prices,
                priced, collections, refunds, clock);
    }

    /** 零售门店订单已付、取消、退款 → 送审行与任务（S4）；提交后通知型，恢复任务兜底。 */
    @Bean
    @ConditionalOnMissingBean(BeautyStoreOrderEventConsumer.class)
    BeautyStoreOrderEventConsumer beautyStoreOrderEventConsumer(StoreSaleCheckout storeSaleCheckout,
            BeautyNotices notices, ObjectMapper json) {
        return new BeautyStoreOrderEventConsumer(storeSaleCheckout, notices, json);
    }

    @Bean(name = "beautyStoreSaleRecoveryJob")
    @Profile("api")
    @ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
    BeautyStoreSaleRecoveryJob beautyStoreSaleRecoveryJob(StoreSaleCheckout storeSaleCheckout,
            ServiceAftersaleServiceImpl serviceAftersaleServiceImpl) {
        return new BeautyStoreSaleRecoveryJob(storeSaleCheckout, serviceAftersaleServiceImpl);
    }

    @Bean(name = "beautyStoreSaleRecoveryDeclaration")
    @Profile("api")
    @ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
    JobDeclaration beautyStoreSaleRecoveryDeclaration() {
        return new JobDeclaration("beauty-store-sale-recovery", "美业门店订单送审恢复",
                "建单结果不明的同号重调、取消中的再取消、待付单定时向零售刷新、补记没记完的履约、补上漏掉的退款并收尾、查售后退款的结果", "beauty-core",
                "*/30 * * * * *", true, 120, 120, true, false);
    }

    @Bean
    BeautyNoticeScan beautyNoticeScan(AppointmentPersistence db, BookingMappers.SegmentMapper segments,
            OverrunReader overruns, TradeExceptionServiceImpl exceptions, BeautyNotices notices,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new BeautyNoticeScan(db, segments, overruns, exceptions, notices, clock);
    }

    @Bean
    ServiceSubmissionServiceImpl serviceSubmissionServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            @Qualifier("beautyReceptionClock") Clock clock,
            BeautyMappers.TradeBindingMapper bindings,
            StoreSaleCheckout storeSaleCheckout,
            PricedCheckout pricedCheckout,
            BeautyMappers.StorePolicyMapper policies,
            RedoAppointments redos) {
        return new ServiceSubmissionServiceImpl(
                db,
                access,
                query,
                orders,
                tasks,
                submissions,
                bindings,
                clock,
                storeSaleCheckout,
                pricedCheckout,
                new CheckoutBenefits(db, policies, access),
                redos);
    }

    /** 顾客看自己的服务单账单、自己付（TDD-美业顾客自助付款与加项确认 §2.2）。 */
    @Bean
    CustomerCheckout customerCheckout(AppointmentPersistence db, WorkOrderVisitors visitors,
            ServiceSubmissionQuery query, BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings, ServiceSubmissionServiceImpl checkout,
            StoreSaleCheckout storeSales, PricedCheckout priced, StoreCapabilities capabilities, StorePrices prices,
            RedoAppointments redos, DisplayNames names, ItemProposals proposals,
            ObjectProvider<IndustryOrderRefundPort> refunds) {
        return new CustomerCheckout(db, visitors, query, submissions, bindings, checkout, storeSales, priced,
                capabilities, prices, redos, names, proposals, refunds);
    }

    /** 做过的服务项目退款或补做（TDD-美业售后与按量退）。轻量审批、素材存储只有嵌入部署有。 */
    @Bean
    ServiceAftersaleServiceImpl serviceAftersaleServiceImpl(
            AppointmentPersistence db,
            AppointmentAccess access,
            ServiceExecutionAccess execution,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.ServiceAftersaleMapper aftersales,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            ObjectProvider<IndustryOrderRefundPort> refunds,
            ObjectProvider<IndustryTerminalRefundPort> terminalRefunds,
            ObjectProvider<LightApprovalPort> approvals,
            ObjectProvider<MediaStore> media,
            ObjectProvider<CashSteps> cashSteps,
            RedoAppointments redos,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ServiceAftersaleServiceImpl(db, access, execution, orders, tasks, bindings, submissions, aftersales,
                storeOrders, refunds, terminalRefunds, approvals, media, cashSteps, redos, clock);
    }

    /** 收退款异常待办（TDD-美业收退款异常待办）。 */
    @Bean
    TradeExceptionServiceImpl tradeExceptionServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            BeautyMappers.ServiceSubmissionMapper submissions,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            ObjectProvider<IndustryOrderRefundPort> refunds,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new TradeExceptionServiceImpl(db, access, submissions, storeOrders, refunds, clock);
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
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier("beautyReceptionClock") Clock clock,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            BeautyMappers.SourceAllocationGuardMapper guards,
            StoreSaleCheckout storeSaleCheckout,
            RedoAppointments redos) {
        return new WorkOrderBillServiceImpl(
                db,
                access,
                query,
                orders,
                tasks,
                submissions,
                bindings,
                manager,
                clock,
                storeOrders,
                guards,
                storeSaleCheckout,
                redos);
    }
}
