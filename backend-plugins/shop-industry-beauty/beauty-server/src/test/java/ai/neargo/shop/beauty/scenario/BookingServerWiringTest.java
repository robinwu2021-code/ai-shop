package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.shop.beauty.config.BeautyAppointmentConfiguration;
import ai.neargo.shop.beauty.config.BeautyMerchantClientConfiguration;
import ai.neargo.shop.beauty.job.AppointmentRecoveryJob;
import ai.neargo.shop.beauty.job.ReceptionRecoveryJob;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.port.RemoteResourceBookingPort;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort;
import ai.neargo.shop.svc.InternalHttp;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Actual core + remote-owner configurations prove local source/provider/executor graph is acyclic. */
class BookingServerWiringTest {
    @SuppressWarnings({"rawtypes", "unchecked"})
    private ApplicationContextRunner runner() {
        var runner = new ApplicationContextRunner().withUserConfiguration(
                BeautyAppointmentConfiguration.class, BeautyMerchantClientConfiguration.class, BeautyModuleHandles.class)
                .withPropertyValues("shop.beauty.enabled=true", "shop.beauty.deployment=standalone")
                .withBean(InternalHttp.class, () -> new InternalHttp(service -> {
                    throw new AssertionError("target lookup while constructing source/executor graph");
                }, "key"))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean("dataSource", DataSource.class, () -> mock(DataSource.class))
                .withBean("transactionManager", PlatformTransactionManager.class,
                        () -> mock(PlatformTransactionManager.class))
                .withBean(ServiceCatalogQueryService.class, () -> mock(ServiceCatalogQueryService.class));
        for (Class type : new Class[] {BeautyMappers.AppointmentMapper.class,
                BeautyMappers.AppointmentArrangementMapper.class,
                BeautyMappers.AppointmentItemMapper.class,
                BeautyMappers.StorePolicyMapper.class,
                BeautyMappers.StorePolicyVersionMapper.class, BeautyMappers.ReceptionOperationMapper.class,
                BeautyMappers.GuestClaimReceiptMapper.class, BeautyMappers.ArrivalChallengeMapper.class,
                BeautyMappers.WorkOrderMapper.class,
                BeautyMappers.ServiceTaskMapper.class, BeautyMappers.ServiceStepMapper.class,
                BeautyMappers.ServiceParticipationMapper.class, BeautyMappers.ServiceSubmissionMapper.class,
                BeautyMappers.ServiceExecutionFenceMapper.class, BeautyMappers.ServiceExecutionStockIntentMapper.class,
                BeautyMappers.SourceObservationMapper.class, BeautyMappers.SourceAllocationGuardMapper.class,
                BeautyMappers.TradeBindingMapper.class}) {
            runner = runner.withBean(type, () -> mock(type));
        }
        // 资源预约引擎在行业库（TDD-美业预约收口行业库 B2/B3）：引擎的 Mapper（行业句柄由宿主别名到主库）
        for (Class type : ai.neargo.shop.beauty.booking.mapper.BookingMappers.class.getDeclaredClasses()) {
            if (type.isInterface()) runner = runner.withBean(type, () -> mock(type));
        }
        return runner;
    }
    @Test void standaloneServerHasLocalUniqueSourceAndRemoteOwnerWithoutProviderConstructorCycle() {
        runner().withPropertyValues("spring.profiles.active=api").run(ctx -> {
            assertThat(ctx).hasNotFailed().doesNotHaveBean(ResourceSourceAuthorityPort.class)
                    .hasSingleBean(ResourceBookingPort.class).hasSingleBean(WorkOrderService.class)
                    .hasSingleBean(AppointmentRecoveryJob.class).hasSingleBean(ReceptionRecoveryJob.class);
            assertThat(ctx.getBeansOfType(JobDeclaration.class).values()).extracting(JobDeclaration::handlerName)
                    .containsExactlyInAnyOrder(ctx.getBean(AppointmentRecoveryJob.class).name(),
                            ctx.getBean(ReceptionRecoveryJob.class).name());
            assertThat(ctx.getBean(ResourceBookingPort.class)).isInstanceOf(RemoteResourceBookingPort.class);
        });
    }
    @Test void opsAndNoApiShapeDoNotRegisterRecoveryJob() {
        for (String profiles : new String[] {"ops", ""}) {
            runner().withPropertyValues("spring.profiles.active=" + profiles).run(ctx -> assertThat(ctx)
                    .hasNotFailed().doesNotHaveBean(AppointmentRecoveryJob.class)
                    .doesNotHaveBean(ReceptionRecoveryJob.class).doesNotHaveBean(JobDeclaration.class));
        }
    }
}
