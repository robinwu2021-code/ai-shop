package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.config.MybatisPlusConfig;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.filter.RegexPatternTypeFilter;
import org.springframework.util.ClassUtils;

import java.util.Arrays;
import java.util.UUID;
import java.util.regex.Pattern;

/** 销售渠道由构建决定，渠道 Mapper 只由本模块注册。 */
class CommerceMapperScanIsolationTest {
    @Test
    void channelComponentsFollowBuildProfilesIndependentlyOfThePlatformMall() {
        var loader = getClass().getClassLoader();
        boolean enabled = Boolean.getBoolean("channel.build.embedded");
        assertThat(ClassUtils.isPresent("ai.neargo.shop.commerce.config.CommerceCoreAutoConfiguration", loader))
                .isEqualTo(enabled);
        assertThat(ClassUtils.isPresent("ai.neargo.shop.commerce.config.CommerceWebAutoConfiguration", loader))
                .isEqualTo(enabled);
        assertThat(ClassUtils.isPresent("ai.neargo.shop.commerce.channel.CommerceFoodSourceClientAutoConfiguration",
                loader)).isEqualTo(enabled);
        assertThat(ClassUtils.isPresent("ai.neargo.shop.food.commerce.config.FoodCatalogBindingAutoConfiguration",
                loader)).isEqualTo(Boolean.getBoolean("channel.build.food"));
        assertThat(ClassUtils.isPresent("ai.neargo.shop.retail.commerce.config.RetailCommerceAutoConfiguration",
                loader)).isEqualTo(Boolean.getBoolean("channel.build.retail"));
        assertThat(ClassUtils.isPresent("ai.neargo.commerce.api.mall.MallFacade", loader)).isTrue();
    }

    @Test
    void tradeChannelEndpointsRequireThePackagedChannelRegardlessOfReceivableAdmission() {
        for (boolean admission : new boolean[] {true, false}) {
            var environment = new org.springframework.mock.env.MockEnvironment()
                    .withProperty("shop.trade.channel.enabled", Boolean.toString(admission));
            environment.setActiveProfiles("api");
            var scanner = new ClassPathScanningCandidateComponentProvider(false, environment);
            scanner.addIncludeFilter(new RegexPatternTypeFilter(Pattern.compile(
                    ".*\\.(BizChannel(OrderPolicy|AfterSaleDecision)Controller|InternalIndustryChannelOrderEndpoint"
                            + "|InternalChannel(AfterSale|Fulfillment)SourceController)")));
            assertThat(scanner.findCandidateComponents("ai.neargo.shop.portal"))
                    .hasSize(Boolean.getBoolean("channel.build.embedded") ? 5 : 0);
        }
    }

    @Test
    void globalHostMapperScanExcludesCommerce() {
        var scans = MybatisPlusConfig.class.getAnnotationsByType(MapperScan.class);
        var broad =
                Arrays.stream(scans)
                        .filter(
                                scan ->
                                        Arrays.asList(scan.basePackages())
                                                .contains("ai.neargo.shop"))
                        .findFirst()
                        .orElseThrow();
        assertThat(
                        Arrays.stream(broad.excludeFilters())
                                .flatMap(filter -> Arrays.stream(filter.pattern()))
                                .anyMatch(
                                        regex ->
                                                Pattern.matches(
                                                        regex,
                                                        "ai.neargo.shop.commerce.mapper.CommerceMappers$AccountMapper")))
                .isTrue();
    }

    @Test
    void globalScanAloneDoesNotRegisterPackagedMappers() throws Exception {
        String mapper = "ai.neargo.shop.commerce.mapper.CommerceMappers$AccountMapper";
        assumeTrue(
                ClassUtils.isPresent(mapper, getClass().getClassLoader()),
                "commerce-embedded build only");
        Class<?> type = ClassUtils.forName(mapper, getClass().getClassLoader());
        new ApplicationContextRunner()
                .withUserConfiguration(MybatisPlusConfig.class)
                .withPropertyValues(
                        "spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL",
                        "spring.datasource.username=sa",
                        "spring.datasource.password=")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context.getBeanNamesForType(type)).isEmpty();
                        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(ModuleDataSourceRegistrar.class)
    static class ModuleHandles {}

    @Test
    void packagedChannelsRegisterTheirOwnMappersAndOnlyTheRequestedPublicSurface() {
        var loader = getClass().getClassLoader();
        var imports = ImportCandidates.load(AutoConfiguration.class, loader).getCandidates().stream()
                .filter(name -> name.startsWith("ai.neargo.shop.commerce.")
                        || name.startsWith("ai.neargo.shop.retail.commerce."))
                .map(name -> ClassUtils.resolveClassName(name, loader)).toArray(Class<?>[]::new);
        boolean packed = Boolean.getBoolean("channel.build.embedded");
        assertThat(imports.length > 0).isEqualTo(packed);
        for (String profile : new String[] {"api", "ops"}) {
            new ApplicationContextRunner()
                    .withUserConfiguration(PrimaryPersistenceConfiguration.class, ModuleHandles.class)
                    .withConfiguration(AutoConfigurations.of(imports))
                    .withBean(StoreDirectoryPort.class, () -> mock(StoreDirectoryPort.class))
                    .withPropertyValues("spring.profiles.active=" + profile,
                            "shop.commerce.migration=MIGRATE",
                            "spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                            "spring.datasource.username=sa", "spring.datasource.password=")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context.containsBean("commerceSchemaReady")).isEqualTo(packed);
                        assertThat(context.containsBean("channelAccountService")).isEqualTo(packed);
                        assertThat(context.containsBean("commerceGatewayRegistry")).isEqualTo(packed);
                        assertThat(context.containsBean("commerceRequestScope")).isEqualTo(packed && profile.equals("api"));
                        assertThat(context.containsBean("commerceOperatorScope")).isEqualTo(packed && profile.equals("ops"));
                        assertThat(context.containsBean("ai.neargo.shop.retail.commerce.config.RetailCommerceAutoConfiguration"))
                                .isEqualTo(Boolean.getBoolean("channel.build.retail"));
                    });
        }
    }
}
