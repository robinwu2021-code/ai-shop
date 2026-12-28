package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BusinessModules;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.gateway.core.function.FunctionRegistry;
import ai.neargo.shop.gateway.core.function.ShopFunctionModules;
import ai.neargo.shop.gateway.core.function.port.RegistryModuleAvailability;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;

/** 同一组断言覆盖默认宿主、内嵌业务和独立服务入口。期望来自 Maven，不读取被测装配结果。 */
class BusinessModuleBoundaryTest {
    private final String food = System.getProperty("food.build.shape", "retail");
    private final String beauty = System.getProperty("beauty.build.shape", "retail");
    private final boolean channel = Boolean.getBoolean("channel.build.embedded");

    @Test
    void publishedModulesMatchTheBuild() {
        var modules = BusinessModules.packaged();
        assertThat(modules.contains("food")).isEqualTo(!food.equals("retail"));
        assertThat(modules.contains("beauty")).isEqualTo(!beauty.equals("retail"));
        assertThat(modules.contains("sales-channel")).isEqualTo(channel);
        assertThat(modules.contains("food-commerce")).isEqualTo(Boolean.getBoolean("channel.build.food"));
        assertThat(modules.contains("retail-commerce")).isEqualTo(Boolean.getBoolean("channel.build.retail"));
        assertThat(BusinessModules.customer()).containsExactlyElementsOf(modules.stream()
                .filter(code -> code.equals("food") || code.equals("beauty")).toList());
        assertThat(BusinessModules.supports(BizPerms.BOOKING_VIEW)).isEqualTo(!beauty.equals("retail"));
        assertThat(BusinessModules.supports(Perms.SYSTEM_COMMERCE_READ)).isEqualTo(channel);
        assertThat(BusinessModules.supports(Perms.COMMERCE_PLATFORM_ORDERS_READ)).isTrue();
    }

    @Test
    void permissionsFollowThePackageEvenWhenMallSettingsDisagree() {
        for (boolean mall : new boolean[] {false, true}) {
            new ApplicationContextRunner()
                    .withUserConfiguration(ShopFunctionModules.class, FunctionRegistry.class,
                            RegistryModuleAvailability.class)
                    .withPropertyValues("commerce.enabled=" + mall)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var points = context.getBean(FunctionRegistry.class);
                        var modules = context.getBean(RegistryModuleAvailability.class);
                        assertThat(modules.available("food")).isEqualTo(!food.equals("retail"));
                        assertThat(modules.available("service")).isEqualTo(!beauty.equals("retail"));
                        assertThat(points.registered(Realm.MERCHANT, BizPerms.BOOKING_VIEW))
                                .isEqualTo(!beauty.equals("retail"));
                        assertThat(points.registered(Realm.MERCHANT, BizPerms.SERVICE_TASK_SELF))
                                .isEqualTo(!beauty.equals("retail"));
                        assertThat(points.registered(Realm.MERCHANT, BizPerms.ORDER_VIEW)).isTrue();
                        assertThat(points.registered(Realm.OPERATOR, Perms.SYSTEM_COMMERCE_READ)).isEqualTo(channel);
                        assertThat(points.registered(Realm.OPERATOR, Perms.SYSTEM_COMMERCE_UPDATE)).isEqualTo(channel);
                        assertThat(points.registered(Realm.OPERATOR, Perms.COMMERCE_PLATFORM_ORDERS_READ))
                                .isEqualTo(mall);
                    });
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(ModuleDataSourceRegistrar.class)
    static class Pools {}

    @Test
    void industryPoolRequiresALocalWriterUnlessShared() {
        boolean local = food.equals("embedded") || beauty.equals("embedded");
        var runner = new ApplicationContextRunner()
                .withUserConfiguration(PrimaryPersistenceConfiguration.class, Pools.class)
                .withPropertyValues("spring.datasource.url=jdbc:h2:mem:primary",
                        "shop.datasources.vertical.url=jdbc:h2:mem:vertical",
                        "shop.modules.industry.datasource=vertical");
        runner.withPropertyValues("shop.datasources.vertical.url=").run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("shop.datasources.vertical.url"));
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.containsBean("industryDataSource")).isEqualTo(local);
            assertThat(context.containsBean("verticalDataSource")).isEqualTo(local);
            assertThat(context.containsBean("verticalSqlSessionFactory")).isEqualTo(local);
            assertThat(context.containsBean("verticalTxManager")).isEqualTo(local);
        });
        runner.withPropertyValues("shop.modules.trade.datasource=vertical").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean("tradeDataSource")).isSameAs(context.getBean("verticalDataSource"));
        });
    }
}
