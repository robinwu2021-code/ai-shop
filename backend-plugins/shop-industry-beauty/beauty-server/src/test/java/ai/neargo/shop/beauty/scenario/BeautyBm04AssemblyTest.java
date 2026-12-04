package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.beauty.config.BeautyAppointmentConfiguration;
import ai.neargo.shop.beauty.config.BeautyChannelAutoConfiguration;
import ai.neargo.shop.beauty.config.BeautyCheckoutClientConfiguration;
import ai.neargo.shop.beauty.config.BeautyMerchantClientConfiguration;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.job.ReceptionRecoveryJob;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.port.RemoteCheckoutPort;
import ai.neargo.shop.beauty.server.api.InternalBeautyGuestController;
import ai.neargo.shop.beauty.server.api.InternalBeautyOperationController;
import ai.neargo.shop.beauty.server.api.InternalBeautyReceptionController;
import ai.neargo.shop.beauty.server.api.InternalBeautySubmissionController;
import ai.neargo.shop.beauty.server.api.InternalBeautyTraceController;
import ai.neargo.shop.beauty.server.api.InternalBeautyWorkOrderController;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.beauty.spi.BeautyReceptionInternalApi;
import ai.neargo.shop.spi.security.InternalReply;
import ai.neargo.shop.spi.trade.CheckoutPort;
import ai.neargo.shop.svc.InternalHttp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import javax.sql.DataSource;

/**
 * Context selection is component evidence only; packaged/two-process deployment remains deferred.
 */
class BeautyBm04AssemblyTest {
    @Test
    void deliveredAppointmentOpeningRequiresEveryImplementation() throws Exception {
        assertThat(
                        AppointmentService.class
                                .getMethod(
                                        "openWorkOrderFromAppointment",
                                        String.class,
                                        String.class,
                                        String.class,
                                        String.class,
                                        OpenAppointmentWorkOrderReq.class,
                                        String.class)
                                .isDefault())
                .isFalse();
    }

    @Test
    void wireAddsNoMigrationAndPublicApiCountsRemainStable() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.exists(root.resolve("backend/pom.xml"))) {
            root = root.getParent();
        }
        var frozen =
                Map.ofEntries(
                        Map.entry(
                                "V599__checkout_source_foundation.sql",
                                "5a8e346341e5b378403761f2a77555c0558ff6b27a6071584207a9d8f9e14d3b"),
                        Map.entry(
                                "V600__checkout_payment_operation.sql",
                                "ca76b6512cf79c6f25fa71a4441f533e03cc609c6320611a0dcdc9634a10f745"));
        for (var entry : frozen.entrySet()) {
            // 结账两条是主库迁移（原 V53x/V54x，已改号为 V599/V600）；美业私有迁移已退役（TDD-美业域迁移新库第 15 项）
            String prefix =
                    entry.getKey().contains("__checkout_")
                            ? "backend/shop-app/src/main/resources/db/migration/"
                            : "backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/";
            assertThat(
                            HexFormat.of()
                                    .formatHex(
                                            MessageDigest.getInstance("SHA-256")
                                                    .digest(
                                                            Files.readAllBytes(
                                                                    root.resolve(
                                                                            prefix
                                                                                    + entry
                                                                                            .getKey())))))
                    .isEqualTo(entry.getValue());
        }
        var metadata =
                JsonMapper.builder()
                        .build()
                        .readTree(
                                Files.readString(
                                        root.resolve(
                                                "docs/technical/design/schema/beauty-api-design.json")));
        int targets = 0;
        for (var module : metadata.path("modules")) {
            targets += module.path("apis").size();
        }
        assertThat(targets).isEqualTo(160);
        assertThat(metadata.path("bm04Protocol").path("publicMethods").size()).isEqualTo(18);
        assertThat(
                        Arrays.stream(BeautyReceptionInternalApi.class.getDeclaredMethods())
                                .filter(
                                        method ->
                                                method.getReturnType().equals(InternalReply.class))
                                .count())
                .isEqualTo(19);
        assertThat(metadata.path("bm04Protocol").path("status").asString())
                .contains("DEPLOYMENT_DEFERRED");
    }

    private ApplicationContextRunner host() {
        return new ApplicationContextRunner()
                .withClassLoader(
                        new FilteredClassLoader(
                                "ai.neargo.shop.beauty.config.BeautyAutoConfiguration"))
                .withUserConfiguration(BeautyChannelAutoConfiguration.class)
                .withBean(
                        InternalHttp.class,
                        () -> new InternalHttp(service -> Optional.empty(), "secret"))
                .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
                .withPropertyValues(
                        "shop.services.internal-token=secret", "shop.beauty.deployment=standalone");
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private ApplicationContextRunner server() {
        var runner =
                new ApplicationContextRunner()
                        .withUserConfiguration(
                                BeautyModuleHandles.class,
                                BeautyAppointmentConfiguration.class,
                                BeautyMerchantClientConfiguration.class,
                                BeautyCheckoutClientConfiguration.class,
                                InternalBeautyGuestController.class,
                                InternalBeautyOperationController.class,
                                InternalBeautyReceptionController.class,
                                InternalBeautySubmissionController.class,
                                InternalBeautyTraceController.class,
                                InternalBeautyWorkOrderController.class)
                        .withPropertyValues(
                                "shop.beauty.enabled=true", "shop.beauty.deployment=standalone")
                        .withBean(
                                InternalHttp.class,
                                () ->
                                        new InternalHttp(
                                                service -> {
                                                    throw new AssertionError(
                                                            "target lookup while constructing"
                                                                + " source/executor graph");
                                                },
                                                "key"))
                        .withBean(ObjectMapper.class, ObjectMapper::new)
                        .withBean("dataSource", DataSource.class, () -> mock(DataSource.class))
                        .withBean(
                                "transactionManager",
                                PlatformTransactionManager.class,
                                () -> mock(PlatformTransactionManager.class))
                        .withBean(
                                ServiceCatalogQueryService.class,
                                () -> mock(ServiceCatalogQueryService.class));
        for (Class type :
                new Class[] {
                    BeautyMappers.AppointmentMapper.class,
                    BeautyMappers.AppointmentArrangementMapper.class,
                    BeautyMappers.AppointmentItemMapper.class,
                    BeautyMappers.StorePolicyMapper.class,
                    BeautyMappers.StorePolicyVersionMapper.class,
                    BeautyMappers.ReceptionOperationMapper.class,
                    BeautyMappers.GuestClaimReceiptMapper.class,
                    BeautyMappers.ArrivalChallengeMapper.class,
                    BeautyMappers.WorkOrderMapper.class,
                    BeautyMappers.ServiceTaskMapper.class,
                    BeautyMappers.ServiceStepMapper.class,
                    BeautyMappers.ServiceParticipationMapper.class,
                    BeautyMappers.ServiceSubmissionMapper.class,
                    BeautyMappers.ServiceExecutionFenceMapper.class,
                    BeautyMappers.ServiceExecutionStockIntentMapper.class,
                    BeautyMappers.SourceObservationMapper.class,
                    BeautyMappers.SourceAllocationGuardMapper.class,
                    BeautyMappers.TradeBindingMapper.class
                }) {
            runner = runner.withBean(type, () -> mock(type));
        }
        // 资源预约引擎在行业库（TDD-美业预约收口行业库 B2/B3）：引擎的 Mapper（行业句柄由宿主别名到主库）
        for (Class type : ai.neargo.shop.beauty.booking.mapper.BookingMappers.class.getDeclaredClasses()) {
            if (type.isInterface()) runner = runner.withBean(type, () -> mock(type));
        }
        return runner;
    }

    @Test
    void embeddedHostServerRetailDisabledAndOpsSelectOnlyExpectedBeans() {
        server().withPropertyValues("spring.profiles.active=api")
                .run(
                        context -> {
                            assertThat(context)
                                    .hasNotFailed()
                                    .hasSingleBean(CheckoutPort.class)
                                    .hasSingleBean(InternalBeautyWorkOrderController.class)
                                    .hasSingleBean(WorkOrderService.class)
                                    .hasSingleBean(ServiceSubmissionService.class)
                                    .hasSingleBean(WorkOrderBillService.class);
                            assertThat(context.getBean(CheckoutPort.class))
                                    .isInstanceOf(RemoteCheckoutPort.class);
                            assertThat(
                                            context.getBean(WorkOrderService.class)
                                                    .getClass()
                                                    .getSimpleName())
                                    .isEqualTo("WorkOrderServiceImpl");
                        });
        for (String profile : new String[] {"ops", ""}) {
            server().withPropertyValues("spring.profiles.active=" + profile)
                    .run(
                            context -> {
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(InternalBeautyGuestController.class)
                                        .doesNotHaveBean(InternalBeautyOperationController.class)
                                        .doesNotHaveBean(InternalBeautyReceptionController.class)
                                        .doesNotHaveBean(InternalBeautySubmissionController.class)
                                        .doesNotHaveBean(InternalBeautyTraceController.class)
                                        .doesNotHaveBean(InternalBeautyWorkOrderController.class)
                                        .doesNotHaveBean(ReceptionRecoveryJob.class);
                            });
        }
        host().withPropertyValues("shop.beauty.enabled=true", "shop.services.internal-token=")
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(WorkOrderService.class));
        host().withPropertyValues("shop.beauty.enabled=true")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            for (Class<?> service :
                                    new Class<?>[] {
                                        GuestRegistrationService.class,
                                        ReceptionService.class,
                                        WorkOrderService.class,
                                        ServiceSubmissionService.class,
                                        WorkOrderBillService.class
                                    }) {
                                assertThat(context.getBeansOfType(service)).hasSize(1);
                                assertThat(context.getBean(service).getClass().getSimpleName())
                                        .startsWith("Remote");
                            }
                            assertThat(context).doesNotHaveBean(DataSource.class);
                        });
        host().withPropertyValues("shop.beauty.enabled=false")
                .run(
                        context -> {
                            assertThat(context)
                                    .hasNotFailed()
                                    .doesNotHaveBean(GuestRegistrationService.class)
                                    .doesNotHaveBean(WorkOrderService.class)
                                    .doesNotHaveBean(DataSource.class);
                        });
        host().run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(GuestRegistrationService.class));
        new ApplicationContextRunner()
                .withUserConfiguration(BeautyChannelAutoConfiguration.class)
                .withBean(
                        InternalHttp.class,
                        () -> new InternalHttp(service -> Optional.empty(), "secret"))
                .withPropertyValues("shop.beauty.enabled=true", "shop.beauty.deployment=embedded")
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(GuestRegistrationService.class));
    }
}
