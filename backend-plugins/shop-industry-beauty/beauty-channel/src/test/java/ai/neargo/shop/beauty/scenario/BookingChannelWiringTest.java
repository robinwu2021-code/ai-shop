package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.config.BeautyChannelAutoConfiguration;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.AppointmentAvailabilityService;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort;
import ai.neargo.shop.svc.InternalBindings;
import ai.neargo.shop.svc.InternalHttp;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Real channel-only host wiring contains one reverse provider and no eager HTTP calls. */
class BookingChannelWiringTest {
    @Test void channelOnlyHostHasExactlyOneRemoteSourceAndFourTypedServicesWithoutResolvingTargets() {
        var runner = new ApplicationContextRunner().withConfiguration(
                AutoConfigurations.of(BeautyChannelAutoConfiguration.class))
                .withBean(InternalHttp.class, () -> new InternalHttp(service -> {
                    throw new AssertionError("HTTP target lookup during bean construction creates topology cycle");
                }, "key"))
                // 87311602b 起任务准备的远程端口要用宿主的 InternalBindings（独立部署时由平台装配）
                .withBean(InternalBindings.class, () -> new InternalBindings("key"));
        runner.withPropertyValues("shop.beauty.enabled=true", "shop.beauty.deployment=standalone").run(ctx -> {
            // 占用在美业自己的行业库，平台不再回调美业核对来源（TDD-美业预约收口行业库 B3）
            assertThat(ctx).hasNotFailed().doesNotHaveBean(ResourceSourceAuthorityPort.class)
                    .hasSingleBean(AppointmentService.class).hasSingleBean(AppointmentAvailabilityService.class)
                    .hasSingleBean(ServiceOperationQueryService.class).hasSingleBean(ServiceOperationRecoveryService.class);
        });
        for (String[] properties : new String[][] {{"shop.beauty.enabled=false", "shop.beauty.deployment=standalone"},
                {"shop.beauty.enabled=true", "shop.beauty.deployment=embedded"}}) {
            runner.withPropertyValues(properties).run(ctx -> assertThat(ctx).hasNotFailed()
                    .doesNotHaveBean(ResourceSourceAuthorityPort.class).doesNotHaveBean(AppointmentService.class));
        }
    }
}
