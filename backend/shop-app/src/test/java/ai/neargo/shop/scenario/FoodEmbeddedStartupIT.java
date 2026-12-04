package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.ShopApplication;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.inventory.domain.mapper.InventoryExactSupportMapper;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.trade.mapper.IndustryPartialFulfillmentMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Real embedded host startup against a disposable native database; never uses deployment
 * credentials.
 */
@EnabledIfEnvironmentVariable(named = "FOOD_HOST_SMOKE_DISPOSABLE", matches = "true")
@ActiveProfiles({"api", "ops", "testcfg"})
@SpringBootTest(
        classes = ShopApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "shop.food.enabled=true",
            "shop.food.deployment=embedded",
            "shop.food.migration.mode=migrate",
            "shop.seed.enabled=false",
            "shop.job.enabled=false",
            "shop.outbox.enabled=false",
            "shop.pay.deployment=standalone",
            // 同 application-test.yml：网关登记要求 PAY 有地址；没有 near-pay 进程，支付由 support/FakeNearPay* 顶替
            "shop.services.targets.PAY=http://127.0.0.1:9",
            "spring.sql.init.mode=never",
            "spring.flyway.enabled=true",
            "spring.flyway.placeholder-replacement=false"
        })
class FoodEmbeddedStartupIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String root = System.getenv("FOOD_HOST_SMOKE_JDBC_URL");
        if (root == null || !root.matches("jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/food_host_smoke(?:_[a-z0-9_]{1,32})?")) {
            throw new IllegalArgumentException("Disposable loopback database required");
        }
        registry.add(
                "spring.datasource.url", () -> root + "?allowPublicKeyRetrieval=true&useSSL=false");
        registry.add("spring.datasource.username", () -> databaseUser());
        registry.add("spring.datasource.password", () -> databasePassword());
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        // 778f7bc4a 起会员营销句柄必须显式绑定（主应用不连支付库）：与主库同址同账号，同 application-h2db.yml 的做法
        registry.add("shop.datasources.food-smoke-member.url", () -> root + "?allowPublicKeyRetrieval=true&useSSL=false");
        registry.add("shop.datasources.food-smoke-member.username", () -> databaseUser());
        registry.add("shop.datasources.food-smoke-member.password", () -> databasePassword());
        registry.add("shop.modules.member-marketing.datasource", () -> "food-smoke-member");
        // 发票的平台服务库（9daee99fe 起必配）：餐饮原生冒烟不验发票，同 application-h2db.yml 用内存库建表
        registry.add("shop.datasources.service.url", () ->
                "jdbc:h2:mem:food_smoke_svc;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;"
                        + "INIT=RUNSCRIPT FROM 'classpath:schema-service-test.sql'");
        registry.add("shop.datasources.service.username", () -> "sa");
        registry.add("shop.datasources.service.password", () -> "");
        registry.add("shop.datasources.service.driver-class-name", () -> "org.h2.Driver");
        registry.add("shop.inventory.enabled", () -> "true");
        registry.add(
                "shop.inventory.datasource.url",
                () -> root + "_inv?allowPublicKeyRetrieval=true&useSSL=false");
        registry.add("shop.inventory.datasource.username", () -> databaseUser());
        registry.add("shop.inventory.datasource.password", () -> databasePassword());
    }

    // Local persistent MySQL uses a schema-scoped account; disposable containers retain
    // their existing root/empty-password fixture. Never read deployment credentials.
    private static String databaseUser() {
        return System.getenv().getOrDefault("FOOD_HOST_SMOKE_DB_USER", "root");
    }

    private static String databasePassword() {
        String password = System.getenv("FOOD_HOST_SMOKE_DB_PASSWORD");
        if (!"root".equals(databaseUser()) && (password == null || password.isBlank())) {
            throw new IllegalArgumentException("Local MySQL test account requires a password");
        }
        return password == null ? "" : password;
    }

    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate sql;

    @Test
    void nativeMigrationsAndRealHostStartTogether() throws ReflectiveOperationException {
        assertThat(context.getBeansOfType(ai.neargo.shop.svc.ConfigServiceLocator.class)).hasSize(1);
        assertThat(context.getBean("foodMpCatalogController")).isNotNull();
        assertThat(context.getBean("mpCatalogController")).isNotNull();
        assertThat(context.getBeansOfType(SysIdempotentMapper.class)).hasSize(1);
        assertThat(context.getBeansOfType(InventoryDemandPlanPort.class)).hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                Class.forName(
                                        "ai.neargo.shop.food.service.CheckBusinessGuardService")))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                Class.forName(
                                        "ai.neargo.shop.food.service.DiningOrderAuthorityService")))
                .hasSize(1);
        context.getBean(ai.neargo.shop.marketing.campaign.CounterCampaignFence.class).validateSchema();
        assertThat(context.getBean(IndustryPartialFulfillmentMapper.class).pending(1)).hasSizeLessThanOrEqualTo(1);
        assertThat(
                        context.getBean(InventoryExactSupportMapper.class)
                                .policy("absent", "absent", false))
                .isEmpty();
        assertThat(
                        sql.queryForObject(
                                "SELECT MAX(CAST(version AS UNSIGNED)) FROM fnb_flyway_history"
                                        + " WHERE success=1",
                                Integer.class))
                .isEqualTo(Integer.parseInt((String) Class.forName("ai.neargo.shop.food.config.FoodSchemaReady")
                        .getMethod("version").invoke(context.getBean("foodSchemaReady"))));
    }
}
