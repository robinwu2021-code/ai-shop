package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.config.FoodAutoConfiguration;
import ai.neargo.shop.food.config.FoodChannelFulfillmentAutoConfiguration;
import ai.neargo.shop.food.config.FoodChannelFulfillmentSignalAutoConfiguration;
import ai.neargo.shop.food.config.FoodChannelOrderAutoConfiguration;
import ai.neargo.shop.food.config.FoodProperties;
import ai.neargo.shop.food.service.DiningChannelFulfillmentService;
import ai.neargo.shop.food.service.DiningChannelOrderService;
import ai.neargo.shop.food.spi.DiningChannelFulfillmentSignalPort;
import ai.neargo.shop.food.fixture.core.DomainProbes;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

class FoodConditionalWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withPropertyValues("shop.food.migration.mode=off")
            .withConfiguration(AutoConfigurations.of(FoodAutoConfiguration.class))
            .withUserConfiguration(HostScan.class);

    @Test
    void discoversRestaurantAutoConfiguration() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()).getCandidates())
                .contains("ai.neargo.shop.food.config.FoodAutoConfiguration");
    }

    @Test
    void packagedCoreLoadsWithoutRuntimeSwitches() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(FoodAutoConfiguration.class)
                .hasSingleBean(FoodProperties.class)
                .hasSingleBean(DomainProbes.ServiceProbe.class)
                .hasSingleBean(DomainProbes.MapperProbe.class)
                .hasSingleBean(DomainProbes.JobProbe.class));
    }

    @Test
    void fulfillmentEventsAloneCannotActivateChannelsWithoutAnOrderSource() {
        runner.withConfiguration(AutoConfigurations.of(FoodChannelOrderAutoConfiguration.class,
                        FoodChannelFulfillmentAutoConfiguration.class,
                        FoodChannelFulfillmentSignalAutoConfiguration.class))
                .withPropertyValues("shop.food.commerce.fulfillment-events.enabled=true")
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(DiningChannelOrderService.class)
                        .doesNotHaveBean(DiningChannelFulfillmentService.class)
                        .doesNotHaveBean(DiningChannelFulfillmentSignalPort.class));
    }

    @Test
    void invalidMigrationModeFailsAtStartup() {
        runner.withPropertyValues("shop.food.migration.mode=invalid")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = DomainProbes.class)
    static class HostScan {
    }
}
