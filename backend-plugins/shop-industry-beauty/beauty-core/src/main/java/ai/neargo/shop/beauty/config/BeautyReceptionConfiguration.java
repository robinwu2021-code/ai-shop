package ai.neargo.shop.beauty.config;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.shop.beauty.job.ReceptionRecoveryJob;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.CustomerAllergyStore;
import ai.neargo.shop.beauty.policy.CustomerOwnership;
import ai.neargo.shop.beauty.policy.GuestCredentialCrypto;
import ai.neargo.shop.beauty.policy.GuestRegistrationStore;
import ai.neargo.shop.beauty.policy.ReceptionAccess;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.beauty.service.impl.AppointmentCoordinator;
import ai.neargo.shop.beauty.service.impl.AppointmentMatching;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.AppointmentPreparation;
import ai.neargo.shop.beauty.service.impl.BeautyNotices;
import ai.neargo.shop.beauty.service.impl.DisplayNames;
import ai.neargo.shop.beauty.service.impl.GuestRegistrationServiceImpl;
import ai.neargo.shop.beauty.service.impl.ReceptionCoordinator;
import ai.neargo.shop.beauty.service.impl.ReceptionPreparation;
import ai.neargo.shop.beauty.service.impl.ReceptionReassignment;
import ai.neargo.shop.beauty.service.impl.ReceptionRecovery;
import ai.neargo.shop.beauty.service.impl.ReceptionServiceImpl;
import ai.neargo.shop.beauty.service.impl.RedoAppointments;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.beauty.service.impl.WorkOrderCoordinator;
import ai.neargo.shop.beauty.service.impl.WorkOrderPreparation;
import ai.neargo.shop.beauty.service.impl.WorkOrderQuery;
import ai.neargo.shop.beauty.service.impl.WorkOrderServiceImpl;
import ai.neargo.shop.beauty.service.impl.StoreCapabilities;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.beauty.service.impl.WorkOrderPasses;
import ai.neargo.shop.beauty.service.impl.WorkOrderVisitors;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

/**
 * Local reception capabilities use lazy real owner ports, retaining disabled and remote-only
 * deployment shapes.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBeautyEnabled
@Import({BeautySourceConfiguration.class, BeautyServiceDefinitionsConfiguration.class})
public class BeautyReceptionConfiguration {
    @Bean ReceptionRecovery receptionRecovery(AppointmentPersistence db, AppointmentCoordinator appointments,
            AppointmentPreparation preparation, BeautyMappers.ReceptionOperationMapper rows,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new ReceptionRecovery(db, appointments, preparation, rows, clock);
    }
    @Bean
    @Profile("api")
    ReceptionRecoveryJob receptionRecoveryJob(ReceptionRecovery recovery) { return new ReceptionRecoveryJob(recovery); }
    /** Registers metadata only; no local timer or synthetic staff authority is installed. */
    @Bean
    @Profile("api")
    JobDeclaration beautyReceptionRecoveryDeclaration() {
        return new JobDeclaration(
                "beauty-reception-recovery",
                "Beauty reception original operation recovery",
                "Reconcile original resources only; never accept commands, arrive or open orders",
                "beauty-core",
                "0 * * * * *",
                true,
                60,
                120,
                true,
                true);
    }
    @Bean CustomerOwnership customerOwnership(BeautyMappers.GuestClaimReceiptMapper receipts) {
        return new CustomerOwnership(receipts);
    }
    @Bean ReceptionAccess receptionAccess(AppointmentAccess access, ObjectProvider<MerchantOperatorAccessPort> owner) {
        return new ReceptionAccess(access, owner);
    }
    @Bean GuestCredentialCrypto guestCredentialCrypto(
            @Value("${shop.member.guest.credential-key:}") String credentialKey) {
        return new GuestCredentialCrypto(credentialKey);
    }
    @Bean GuestRegistrationStore guestRegistrationStore(BeautyMappers.GuestRegistrationMapper rows,
            GuestCredentialCrypto crypto) {
        return new GuestRegistrationStore(rows, crypto);
    }
    @Bean CustomerAllergyStore customerAllergyStore(BeautyMappers.CustomerAllergyMapper rows,
            GuestRegistrationStore guests, GuestCredentialCrypto crypto) {
        return new CustomerAllergyStore(rows, guests, crypto);
    }
    @Bean ReceptionIdentity receptionIdentity(ReceptionAccess access, GuestRegistrationStore guests,
            ObjectProvider<CustomerIdentityPort> customers) { return new ReceptionIdentity(access, guests, customers); }
    @Bean ReceptionPreparation receptionPreparation(AppointmentPersistence db,
            BeautyMappers.ReceptionOperationMapper operations) { return new ReceptionPreparation(db, operations); }
    @Bean GuestRegistrationServiceImpl guestRegistrationServiceImpl(AppointmentPersistence db, ReceptionAccess access,
            ReceptionIdentity identity, ReceptionPreparation preparations, GuestRegistrationStore guests,
            BeautyMappers.ReceptionOperationMapper operations, BeautyMappers.GuestClaimReceiptMapper receipts,
            CustomerAllergyStore allergies) {
        return new GuestRegistrationServiceImpl(db, access, identity, preparations, guests, operations,
                receipts, allergies);
    }
    @Bean Clock beautyReceptionClock() { return Clock.systemUTC(); }
    @Bean WorkOrderPreparation workOrderPreparation(AppointmentPersistence db, AppointmentCoordinator appointments,
            ai.neargo.shop.beauty.service.impl.ServiceDefinitions definitions, BeautyMappers.StorePolicyMapper policies,
            BeautyMappers.StorePolicyVersionMapper policyVersions) {
        return new WorkOrderPreparation(db, appointments, definitions, policies, policyVersions);
    }
    @Bean ReceptionReassignment receptionReassignment(AppointmentPersistence db, AppointmentAccess access,
            ReceptionAccess receptionAccess, AppointmentCoordinator appointments, AppointmentMatching matching,
            AppointmentPreparation preparations, WorkOrderPreparation workOrders) {
        return new ReceptionReassignment(db, access, receptionAccess, appointments, matching, preparations, workOrders);
    }
    @Bean WorkOrderCoordinator workOrderCoordinator(AppointmentPersistence db, AppointmentAccess access,
            ReceptionAccess receptionAccess, ReceptionIdentity identities, CustomerOwnership ownership,
            ReceptionPreparation operations,
            WorkOrderPreparation preparation, ReceptionReassignment reassignment, AppointmentCoordinator appointments,
            BeautyMappers.ReceptionOperationMapper receptionRows, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.WorkOrderMapper contexts, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions, BeautyNotices notices,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new WorkOrderCoordinator(db, access, receptionAccess, identities, ownership, operations, preparation,
                reassignment, appointments, receptionRows, orders, contexts, tasks, submissions, notices, clock);
    }

    /** 美业所有通知的唯一出口（TDD-美业通知提醒与单据打印）；没有平台事件总线时不发。 */
    @Bean
    BeautyNotices beautyNotices(ObjectProvider<EventPublisher> events, ObjectProvider<GoodsCatalogQueryPort> goods,
            AppointmentPersistence db, StorePrices market,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industry) {
        return new BeautyNotices(events, goods, db, market, industry);
    }

    @Bean
    WorkOrderQuery workOrderQuery(
            AppointmentPersistence db,
            BeautyMappers.WorkOrderMapper contexts,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceStepMapper steps,
            BeautyMappers.ServiceParticipationMapper participations,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.ReceptionOperationMapper operations,
            BeautyMappers.TradeBindingMapper bindings,
            RedoAppointments redos) {
        return new WorkOrderQuery(
                db,
                contexts,
                tasks,
                steps,
                participations,
                submissions,
                operations,
                bindings,
                redos);
    }

    @Bean
    WorkOrderServiceImpl workOrderServiceImpl(
            WorkOrderQuery query,
            AppointmentPersistence db,
            AppointmentAccess access,
            BeautyMappers.WorkOrderMapper orders,
            ServiceSubmissionService submissions,
            WorkOrderBillService bills,
            WorkOrderVisitors visitors,
            StoreCapabilities capabilities) {
        return new WorkOrderServiceImpl(query, db, access, orders, submissions, bills, visitors, capabilities);
    }

    /** 哪位顾客能看这张服务单；看、看账单、付款共用。 */
    @Bean
    WorkOrderVisitors workOrderVisitors(AppointmentPersistence db, AppointmentAccess access,
            BeautyMappers.WorkOrderMapper orders, GuestRegistrationStore guests, WorkOrderPasses passes) {
        return new WorkOrderVisitors(db, access, orders, guests, passes);
    }

    /** 服务单码（TDD-美业顾客自助付款与加项确认 §2.5）。 */
    @Bean
    WorkOrderPasses workOrderPasses(AppointmentPersistence db, AppointmentAccess access,
            BeautyMappers.WorkOrderMapper orders, BeautyMappers.WorkOrderPassMapper passes,
            StoreCapabilities capabilities, DisplayNames names, StorePrices market,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new WorkOrderPasses(db, access, orders, passes, capabilities, names, market, clock);
    }
    @Bean ReceptionCoordinator receptionCoordinator(AppointmentPersistence db, AppointmentAccess access,
            ReceptionAccess receptionAccess, ReceptionIdentity identities, CustomerOwnership ownership,
            ReceptionPreparation preparations, AppointmentCoordinator appointments,
            BeautyMappers.ReceptionOperationMapper operations, BeautyMappers.ArrivalChallengeMapper challenges,
            @Qualifier("beautyReceptionClock") Clock clock, ReceptionReassignment reassignment,
            AppointmentMatching matching, AppointmentPreparation appointmentPreparation,
            WorkOrderCoordinator workOrders) {
        return new ReceptionCoordinator(db, access, receptionAccess, identities, ownership, preparations,
                appointments, operations, challenges, clock, reassignment,
                matching, appointmentPreparation, workOrders);
    }

    @Bean
    ReceptionServiceImpl receptionServiceImpl(
            AppointmentPersistence db,
            AppointmentAccess access,
            BeautyMappers.ArrivalChallengeMapper challenges,
            @Qualifier("beautyReceptionClock") Clock clock,
            ReceptionCoordinator coordinator) {
        return new ReceptionServiceImpl(db, access, challenges, clock, coordinator);
    }
}
