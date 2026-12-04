package ai.neargo.shop.beauty.config;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.job.AppointmentRecoveryJob;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.CustomerOwnership;
import ai.neargo.shop.beauty.policy.ReceptionAccess;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.impl.AppointmentAvailabilityServiceImpl;
import ai.neargo.shop.beauty.service.impl.AppointmentCoordinator;
import ai.neargo.shop.beauty.service.impl.AppointmentMatching;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.AppointmentPreparation;
import ai.neargo.shop.beauty.service.impl.AppointmentRecovery;
import ai.neargo.shop.beauty.service.impl.AppointmentServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceTaskExecutionServiceImpl;
import ai.neargo.shop.beauty.service.impl.GuestRegistrationServiceImpl;
import ai.neargo.shop.beauty.service.impl.ReceptionCoordinator;
import ai.neargo.shop.beauty.service.impl.SchedulingReportServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceOperationQueryServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceTaskStockPreparationCoordinator;
import ai.neargo.shop.beauty.service.impl.ServiceOperationRecoveryServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceSubmissionQuery;
import ai.neargo.shop.beauty.service.impl.WorkOrderCoordinator;
import ai.neargo.shop.beauty.service.impl.WorkOrderPreparation;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/** 美业预约：预约单、修订与资源占用都在行业库（TDD-美业预约收口行业库 B3）。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBeautyEnabled
@Import({BeautyReceptionConfiguration.class, BeautyServiceDefinitionsConfiguration.class,
        BeautyBookingConfiguration.class})
public class BeautyAppointmentConfiguration {
    /** 预约与资源占用都在行业库，一次变更一个行业事务（TDD-美业预约收口行业库 B3）。 */
    @Bean
    AppointmentPersistence appointmentPersistence(BeautyMappers.AppointmentMapper roots,
            BeautyMappers.AppointmentArrangementMapper arrangements, BeautyMappers.AppointmentItemMapper items,
            BeautyBooking booking, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industry) {
        return new AppointmentPersistence(roots, arrangements, items, booking, json, industry);
    }
    @Bean
    AppointmentAccess appointmentAccess(ObjectProvider<MerchantOperatorAccessPort> access,
            CustomerOwnership ownership) {
        return new AppointmentAccess(access, ownership);
    }
    @Bean
    AppointmentMatching appointmentMatching(ServiceCatalogQueryService catalog,
            ObjectProvider<ServiceCatalogFactsPort> stores, BeautyBooking booking,
            ObjectProvider<PersonnelFactsPort> personnel,
            ai.neargo.shop.beauty.service.impl.ServiceDefinitions definitions) {
        return new AppointmentMatching(catalog, stores, booking, personnel, definitions);
    }
    @Bean
    AppointmentPreparation appointmentPreparationService(AppointmentPersistence db, AppointmentAccess access,
            ObjectProvider<CustomerIdentityPort> customers, ObjectProvider<ServiceCatalogFactsPort> products,
            ReceptionIdentity identity, BeautyMappers.ReceptionOperationMapper receptions,
            WorkOrderPreparation workOrders, AppointmentCoordinator coordinator,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new AppointmentPreparation(db, access, customers, products, identity, receptions, workOrders,
                coordinator, clock);
    }

    @Bean
    AppointmentCoordinator appointmentCoordinator(
            AppointmentPersistence db,
            AppointmentAccess access,
            ReceptionAccess receptionAccess) {
        return new AppointmentCoordinator(db, access, receptionAccess);
    }
    /** BAPI-119 首期子集：服务业报表（TDD-服务业报表） */
    @Bean
    SchedulingReportServiceImpl schedulingReportServiceImpl(
            BeautyMappers.AppointmentMapper appointments, AppointmentAccess access) {
        return new SchedulingReportServiceImpl(appointments, access);
    }
    @Bean
    AppointmentServiceImpl appointmentServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            AppointmentMatching matching, AppointmentPreparation preparation, AppointmentCoordinator
            coordinator, ReceptionAccess receptionAccess, WorkOrderCoordinator workOrders) {
        return new AppointmentServiceImpl(db, access, matching, preparation, coordinator, receptionAccess, workOrders);
    }
    @Bean
    AppointmentAvailabilityServiceImpl appointmentAvailabilityServiceImpl(AppointmentMatching matching,
            AppointmentAccess access) {
        return new AppointmentAvailabilityServiceImpl(matching, access);
    }

    @Bean
    ServiceOperationQueryServiceImpl serviceOperationQueryServiceImpl(
            AppointmentPersistence db,
            AppointmentAccess access,
            BeautyMappers.ReceptionOperationMapper receptions,
            BeautyMappers.ServiceSubmissionMapper submissions,
            ServiceSubmissionQuery query,
            ServiceSubmissionAccess sourceAccess,
            ServiceTaskStockPreparationCoordinator taskPreparation) {
        var service =
                new ServiceOperationQueryServiceImpl(
                        db, access, receptions, submissions, query, sourceAccess);
        service.setTaskPreparation(taskPreparation);
        return service;
    }
    @Bean
    AppointmentRecovery appointmentRecovery(AppointmentPersistence db) {
        return new AppointmentRecovery(db);
    }
    @Bean
    @Profile("api")
    AppointmentRecoveryJob appointmentRecoveryJob(AppointmentRecovery recovery) {
        return new AppointmentRecoveryJob(recovery);
    }
    /** External workers discover the bounded reconciliation task; this declaration starts no timer. */
    @Bean
    @Profile("api")
    JobDeclaration beautyAppointmentRecoveryDeclaration() {
        return new JobDeclaration("beauty-appointment-recovery", "美业预约过期清理",
                "过期草稿标为过期、过期预留释放", "beauty-core",
                "0 * * * * *", true, 60, 120, true, true);
    }

    @Bean
    ServiceOperationRecoveryServiceImpl serviceOperationRecoveryServiceImpl(
            AppointmentPersistence db,
            AppointmentAccess access,
            AppointmentCoordinator coordinator,
            BeautyMappers.ReceptionOperationMapper receptions,
            ReceptionAccess receptionAccess,
            ReceptionCoordinator reception,
            WorkOrderCoordinator orders,
            GuestRegistrationServiceImpl guests,
            BeautyMappers.ServiceSubmissionMapper submissions,
            ServiceSubmissionService sources,
            ServiceTaskStockPreparationCoordinator taskPreparation) {
        var service =
                new ServiceOperationRecoveryServiceImpl(
                        db,
                        access,
                        coordinator,
                        receptions,
                        receptionAccess,
                        reception,
                        orders,
                        guests,
                        submissions,
                        sources);
        service.setTaskPreparation(taskPreparation);
        return service;
    }
}
