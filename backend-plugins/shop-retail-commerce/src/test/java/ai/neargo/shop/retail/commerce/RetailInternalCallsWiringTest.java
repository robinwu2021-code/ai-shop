package ai.neargo.shop.retail.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.retail.commerce.api.internal.InternalRetailChannelOrderController;
import ai.neargo.shop.retail.commerce.config.RetailChannelOrderInternalAutoConfiguration;
import ai.neargo.shop.retail.commerce.service.RetailChannelOrderService;
import ai.neargo.shop.svc.SystemScopedInternalCalls;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

/** 同一进程里还有别家的入站校验（例如餐饮渠道）时，零售入口必须拿到零售自己的那一个。 */
class RetailInternalCallsWiringTest {
    @Test
    void retailControllerUsesTheRetailKeysEvenBesideAnotherOwner() {
        new WebApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(RetailChannelOrderInternalAutoConfiguration.class))
                .withPropertyValues(
                        "shop.retail.commerce.enabled=true",
                        "shop.retail.commerce.orders.enabled=true",
                        "shop.retail.commerce.internal.enabled=true")
                .withBean(RetailChannelOrderService.class, () -> mock(RetailChannelOrderService.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(
                        "security",
                        SystemScopedInternalCalls.class,
                        () -> new SystemScopedInternalCalls("OTHER", null, null, Clock.systemUTC()))
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(
                                            ReflectionTestUtils.getField(
                                                    context.getBean(InternalRetailChannelOrderController.class),
                                                    "security"))
                                    .isSameAs(context.getBean("retailChannelOrderInternalSecurity"));
                        });
    }
}
