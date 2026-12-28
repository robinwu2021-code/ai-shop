package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.ShopApplication;
import java.io.IOException;
import java.util.Arrays;
import org.springframework.beans.factory.FactoryBean;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ConfigurationClassPostProcessor;

/** Parse the real host configuration without starting jobs, migrations or external connections. */
class FoodHostConfigurationParsingTest {
    @Test
    void realHostOnlyRegistersPackagedModules() throws IOException {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getDefaultListableBeanFactory().setAllowBeanDefinitionOverriding(false);
            context.getEnvironment().setActiveProfiles("api", "ops", "worker");
            TestPropertyValues.of("shop.job.enabled=true", "shop.commerce.events.enabled=true")
                    .applyTo(context.getEnvironment());
            for (var source : new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))) {
                context.getEnvironment().getPropertySources().addLast(source);
            }
            var tests = getClass().getProtectionDomain().getCodeSource().getLocation().toExternalForm();
            context.getBeanFactory().registerSingleton("productionOnlyScan", new TypeExcludeFilter() {
                @Override
                public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
                    return reader.getResource().getURL().toExternalForm().startsWith(tests);
                }
            });
            context.register(ShopApplication.class);
            var parser = new ConfigurationClassPostProcessor();
            parser.setEnvironment(context.getEnvironment());
            parser.postProcessBeanDefinitionRegistry(context.getDefaultListableBeanFactory());
            var factory = context.getDefaultListableBeanFactory();
            for (String name : factory.getBeanNamesForType(MapperScannerConfigurer.class, false, false)) {
                var scanner = factory.getBean(name, MapperScannerConfigurer.class);
                scanner.setApplicationContext(context);
                // Production scan packages/refs are literal; no refresh is needed to resolve placeholders.
                scanner.setProcessPropertyPlaceHolders(false);
                scanner.postProcessBeanDefinitionRegistry(factory);
            }
            assertThat(factory.getBeanDefinition("sysIdempotentMapper").getFactoryMethodName()).isNull();
            assertThat(context.getBeanDefinition("mpCatalogController").getBeanClassName())
                    .isEqualTo("ai.neargo.shop.portal.mp.MpCatalogController");
            String food = System.getProperty("food.build.shape", "retail");
            String beauty = System.getProperty("beauty.build.shape", "retail");
            assertThat(context.containsBeanDefinition("foodMpCatalogController")).isEqualTo(!food.equals("retail"));
            assertThat(context.containsBeanDefinition("bizStorePolicyController")).isEqualTo(!beauty.equals("retail"));
            assertThat(context.containsBeanDefinition("foodSqlSessionTemplate")).isEqualTo(food.equals("embedded"));
            assertThat(context.containsBeanDefinition("beautySqlSessionTemplate")).isEqualTo(beauty.equals("embedded"));
            boolean channel = Boolean.getBoolean("channel.build.embedded");
            var mappers = Arrays.stream(factory.getBeanDefinitionNames())
                    .map(factory::getBeanDefinition)
                    .map(definition -> definition.getAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE))
                    .filter(Class.class::isInstance)
                    .map(type -> ((Class<?>) type).getPackageName())
                    .toList();
            assertThat(mappers.contains("ai.neargo.shop.food.mapper")).isEqualTo(food.equals("embedded"));
            assertThat(mappers.contains("ai.neargo.shop.beauty.mapper")).isEqualTo(beauty.equals("embedded"));
            assertThat(mappers.contains("ai.neargo.shop.commerce.mapper")).isEqualTo(channel);
            assertThat(context.containsBeanDefinition("commerceSchemaReady")).isEqualTo(channel);
            assertThat(context.containsBeanDefinition("commerceRecoveryDeclaration")).isEqualTo(channel);
            assertThat(context.containsBeanDefinition("commerceProductSourceEventConsumer")).isEqualTo(channel);
            assertThat(context.containsBeanDefinition("commerceTaxSourceEventConsumer")).isEqualTo(channel);
            assertThat(context.containsBeanDefinition("appointmentRecoveryJob")).isEqualTo(beauty.equals("embedded"));
            assertThat(context.containsBeanDefinition("foodScheduledDispatchJob")).isEqualTo(!food.equals("retail"));
            assertThat(context.containsBeanDefinition("foodScopeSigning")).isEqualTo(food.equals("standalone"));
            assertThat(context.containsBeanDefinition("platformRemoteBeautyExecutionSource"))
                    .isEqualTo(beauty.equals("standalone"));
        }
    }
}
